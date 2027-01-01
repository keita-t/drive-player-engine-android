//! What Kotlin asks of the engine: the functions of `Native.kt`.
//!
//! An engine and a sound source are passed as the addresses of what Kotlin owns. `PlayerEngine` and `SoundSource` see to
//! it that no address is used after it was given back, or by two threads while one of them does that.

use std::{
    num::NonZeroU64,
    slice,
    sync::{Mutex, PoisonError},
    time::{Duration, Instant},
};

use drive_player_engine::{Config, Engine, Item, PlayingId, SoundSource};
use drive_player_engine_ffmpeg::FfmpegOpener;
use jni::{
    Env, EnvUnowned,
    errors::{Error, ThrowRuntimeExAndDefault},
    objects::{JByteBuffer, JClass, JLongArray, JObject},
    sys::{jboolean, jfloat, jint, jlong},
};

use crate::host::{Host, HostOrigin, HostOutput, phase_number};

/// An engine, and the bridge to the host it was made for.
struct Handle {
    engine: Engine,
    host: Host,
}

/// # Safety
///
/// `handle` comes from [`create`], and has not been given to [`destroy`].
unsafe fn handle<'a>(handle: jlong) -> &'a Handle {
    // SAFETY: what the caller vouches for.
    unsafe { &*(handle as *const Handle) }
}

/// # Safety
///
/// `sound` comes from `Bridge.openStream`, and has not been given to [`release_sound`].
unsafe fn sound<'a>(sound: jlong) -> &'a Mutex<SoundSource> {
    // SAFETY: what the caller vouches for.
    unsafe { &*(sound as *const Mutex<SoundSource>) }
}

fn playing(id: jlong) -> Option<PlayingId> {
    NonZeroU64::new(id as u64).map(PlayingId::new)
}

fn nanos(nanos: jlong) -> Duration {
    Duration::from_nanos(nanos.max(0) as u64)
}

fn item(env: &Env, handle: &Handle, origin: &JObject, start: jlong) -> Result<Item, Error> {
    Ok(Item::new(HostOrigin::new(env, handle.host.clone(), origin)?).starting_at(nanos(start)))
}

/// Defines a function of `Native.kt`. Whatever goes wrong in it is thrown there.
macro_rules! native {
    (fn $name:ident($env:ident $(, $argument:ident: $type:ty)*) $(-> $result:ty)? $body:block) => {
        #[unsafe(no_mangle)]
        extern "system" fn $name<'local>(
            mut env: EnvUnowned<'local>,
            _class: JClass<'local>
            $(, $argument: $type)*
        ) $(-> $result)? {
            env.with_env(|$env| -> Result<_, Error> { $body }).resolve::<ThrowRuntimeExAndDefault>()
        }
    };
}

native! { fn Java_com_keitat_driveplayer_engine_Native_create(
    env, bridge: JObject<'local>, buffer: jlong, start_buffer: jlong, resume_buffer: jlong, prepare_ahead: jlong
) -> jlong {
    let host = Host::new(env, &bridge)?;
    let config = Config {
        buffer: nanos(buffer),
        start_buffer: nanos(start_buffer),
        resume_buffer: nanos(resume_buffer),
        prepare_ahead: nanos(prepare_ahead),
    };
    let observer = host.clone();
    let engine = Engine::new(config, FfmpegOpener, HostOutput(host.clone()), move |event| observer.tell(&event));
    Ok(Box::into_raw(Box::new(Handle { engine, host })) as jlong)
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_destroy(_env, engine: jlong) {
    // SAFETY: `PlayerEngine` has forgotten the address before it gives it back.
    drop(unsafe { Box::from_raw(engine as *mut Handle) });
    Ok(())
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_load(
    env, engine: jlong, origin: JObject<'local>, start: jlong, play: jboolean
) -> jlong {
    // SAFETY: `PlayerEngine` keeps the engine while it is called, here and below.
    let handle = unsafe { handle(engine) };
    Ok(handle.engine.load(item(env, handle, &origin, start)?, play).get().get() as jlong)
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_setNext(
    env, engine: jlong, after: jlong, origin: JObject<'local>, start: jlong
) -> jlong {
    // SAFETY: as in `load`.
    let handle = unsafe { handle(engine) };
    let item = item(env, handle, &origin, start)?;
    let next = playing(after).and_then(|after| handle.engine.set_next(after, item).ok());
    Ok(next.map_or(0, |next| next.get().get() as jlong))
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_clearNext(_env, engine: jlong, after: jlong) -> jboolean {
    // SAFETY: as in `load`.
    let handle = unsafe { handle(engine) };
    Ok(playing(after).is_some_and(|after| handle.engine.clear_next(after).is_ok()))
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_seek(
    _env, engine: jlong, of: jlong, position: jlong
) -> jboolean {
    // SAFETY: as in `load`.
    let handle = unsafe { handle(engine) };
    Ok(playing(of).is_some_and(|of| handle.engine.seek(of, nanos(position)).is_ok()))
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_play(_env, engine: jlong) {
    // SAFETY: as in `load`.
    unsafe { handle(engine) }.engine.play();
    Ok(())
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_pause(_env, engine: jlong) {
    // SAFETY: as in `load`.
    unsafe { handle(engine) }.engine.pause();
    Ok(())
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_stop(_env, engine: jlong) {
    // SAFETY: as in `load`.
    unsafe { handle(engine) }.engine.stop();
    Ok(())
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_setVolume(_env, engine: jlong, volume: jfloat) {
    // SAFETY: as in `load`.
    unsafe { handle(engine) }.engine.set_volume(volume);
    Ok(())
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_snapshot(
    env, engine: jlong, into: JLongArray<'local>
) {
    // SAFETY: as in `load`.
    let snapshot = unsafe { handle(engine) }.engine.snapshot();
    // In the order of the constants in `Native.kt`.
    let values = [
        snapshot.playing.map_or(0, |playing| playing.get().get() as jlong),
        phase_number(snapshot.phase).into(),
        snapshot.play_requested.into(),
        snapshot.position.as_nanos() as jlong,
        snapshot.advancing.into(),
        snapshot.buffered.as_nanos() as jlong,
        snapshot.duration.map_or(-1, |duration| duration.as_nanos() as jlong),
        snapshot.taken_at.elapsed().as_nanos() as jlong,
    ];
    into.set_region(env, 0, &values)
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_fill(
    env, source: jlong, buffer: JByteBuffer<'local>, offset: jint, frames: jint, heard_in: jlong
) -> jint {
    // SAFETY: the Kotlin `SoundSource` keeps the source while it is called, here and below.
    let mut source = unsafe { sound(source) }.lock().unwrap_or_else(PoisonError::into_inner);
    let samples = frames.max(0) as usize * usize::from(source.spec().channels);
    let (address, capacity) = (env.get_direct_buffer_address(&buffer)?, env.get_direct_buffer_capacity(&buffer)?);
    let offset = offset.max(0) as usize;
    let fits = capacity >= offset + samples * size_of::<f32>();
    if !fits || !(address as usize + offset).is_multiple_of(align_of::<f32>()) {
        return Err(Error::ParseFailed("the buffer is too short, or its sound not aligned".into()));
    }
    // SAFETY: the buffer is that long, aligned, and its owner's to write to, as was checked and as Kotlin sees to.
    let out = unsafe { slice::from_raw_parts_mut(address.add(offset).cast::<f32>(), samples) };
    let now = Instant::now();
    let heard_at = if heard_in >= 0 { now + nanos(heard_in) } else { now.checked_sub(nanos(-heard_in)).unwrap_or(now) };
    Ok(source.fill(out, heard_at) as jint)
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_streamLost(_env, source: jlong) {
    // SAFETY: as in `fill`.
    let alarm = unsafe { sound(source) }.lock().unwrap_or_else(PoisonError::into_inner).alarm();
    alarm.stream_lost();
    Ok(())
} }

native! { fn Java_com_keitat_driveplayer_engine_Native_releaseSound(_env, source: jlong) {
    // SAFETY: the Kotlin `SoundSource` has forgotten the address before it gives it back.
    drop(unsafe { Box::from_raw(source as *mut Mutex<SoundSource>) });
    Ok(())
} }
