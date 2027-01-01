//! What the engine asks of its host, answered by the Kotlin class `Bridge`.

use std::{
    fmt, io,
    sync::{Arc, Mutex},
};

use drive_player_engine::{
    AudioOutput, AudioStream, ByteOrigin, ByteSource, Event, Length, MediaError, OutputError, Phase, PlaybackError,
    SoundSource, StreamSpec,
};
use jni::{
    Env, JavaVM,
    errors::Error,
    jni_sig, jni_str,
    objects::{JLongArray, JObject, JThrowable, JValue},
    refs::Global,
};

/// An exception that a host's code threw, or a call to it that could not be made.
#[derive(Debug)]
pub struct HostError {
    message: String,
    throwable: Option<Global<JThrowable<'static>>>,
}

impl fmt::Display for HostError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.message)
    }
}

impl std::error::Error for HostError {}

impl From<Error> for HostError {
    fn from(error: Error) -> Self {
        match error {
            Error::CaughtJavaException { exception, name, msg, .. } => {
                Self { message: format!("{name}: {msg}"), throwable: Some(exception) }
            }
            other => Self { message: other.to_string(), throwable: None },
        }
    }
}

/// Calls into the host from whatever thread this is. One of the engine's stays attached until it ends.
fn attached<T>(call: impl FnOnce(&mut Env) -> Result<T, Error>) -> Result<T, HostError> {
    JavaVM::singleton()?.attach_current_thread(call).map_err(HostError::from)
}

/// The `Bridge` of one engine.
#[derive(Clone)]
pub struct Host(Arc<Global<JObject<'static>>>);

impl Host {
    pub fn new(env: &Env, bridge: &JObject) -> Result<Self, Error> {
        Ok(Self(Arc::new(env.new_global_ref(bridge)?)))
    }

    /// Tells the host what happened. What it throws is its own business, and `Bridge` sees to that.
    pub fn tell(&self, event: &Event) {
        let _ = attached(|env| self.try_tell(env, event));
    }

    fn try_tell(&self, env: &mut Env, event: &Event) -> Result<(), Error> {
        let bridge = self.0.as_obj();
        let id = |playing: &drive_player_engine::PlayingId| JValue::Long(playing.get().get() as i64);
        match event {
            Event::Opened { playing, info } => {
                let (container, codec) = (env.new_string(&info.container)?, env.new_string(&info.codec)?);
                let exact = matches!(info.length, Length::Exact(_));
                env.call_method(
                    bridge,
                    jni_str!("opened"),
                    jni_sig!("(JLjava/lang/String;Ljava/lang/String;IIIJJZ)V"),
                    &[
                        id(playing),
                        JValue::Object(&container),
                        JValue::Object(&codec),
                        JValue::Int(info.sample_rate as i32),
                        JValue::Int(info.speakers.len() as i32),
                        JValue::Int(info.bits_per_sample.map_or(-1, |bits| bits as i32)),
                        JValue::Long(info.bit_rate.map_or(-1, |rate| rate as i64)),
                        JValue::Long(info.length.frames().map_or(-1, |frames| frames as i64)),
                        JValue::Bool(exact),
                    ],
                )?;
            }
            Event::Started { playing } => {
                env.call_method(bridge, jni_str!("started"), jni_sig!("(J)V"), &[id(playing)])?;
            }
            Event::Ended { playing } => {
                env.call_method(bridge, jni_str!("ended"), jni_sig!("(J)V"), &[id(playing)])?;
            }
            Event::Failed { playing, error } => {
                let message = env.new_string(error.to_string())?;
                let none = JObject::null();
                env.call_method(
                    bridge,
                    jni_str!("failed"),
                    jni_sig!("(JILjava/lang/String;Ljava/lang/Throwable;)V"),
                    &[
                        id(playing),
                        JValue::Int(reason(error)),
                        JValue::Object(&message),
                        JValue::Object(cause(error).map_or(&none, |cause| cause.as_obj())),
                    ],
                )?;
            }
            Event::StateChanged { phase, play_requested } => {
                env.call_method(
                    bridge,
                    jni_str!("stateChanged"),
                    jni_sig!("(IZ)V"),
                    &[JValue::Int(phase_number(*phase)), JValue::Bool(*play_requested)],
                )?;
            }
        }
        Ok(())
    }
}

/// The place of a phase in the Kotlin enumeration `Phase`.
pub fn phase_number(phase: Phase) -> i32 {
    match phase {
        Phase::Idle => 0,
        Phase::Buffering => 1,
        Phase::Ready => 2,
        Phase::Ended => 3,
        Phase::Failed => 4,
    }
}

/// The place of an error's kind in the Kotlin enumeration `EngineException.Reason`.
fn reason(error: &PlaybackError) -> i32 {
    match error {
        PlaybackError::Media(media) => match &**media {
            MediaError::Io(_) => 0,
            MediaError::Unsupported(_) => 1,
            MediaError::Corrupt(_) => 2,
        },
        PlaybackError::Output(_) => 3,
    }
}

/// What the host's own code threw, if that is what an error comes from.
fn cause(error: &PlaybackError) -> Option<&Global<JThrowable<'static>>> {
    let mut source: Option<&(dyn std::error::Error + 'static)> = Some(error);
    while let Some(error) = source {
        // An `io::Error` does not count the error it was made from among its sources.
        let inner = error.downcast_ref::<io::Error>().and_then(|error| error.get_ref());
        let host = inner.and_then(|inner| inner.downcast_ref::<HostError>()).or(error.downcast_ref::<HostError>());
        if let Some(host) = host {
            return host.throwable.as_ref();
        }
        source = error.source();
    }
    None
}

/// A Kotlin `ByteOrigin`.
pub struct HostOrigin {
    host: Host,
    origin: Global<JObject<'static>>,
}

impl HostOrigin {
    pub fn new(env: &Env, host: Host, origin: &JObject) -> Result<Self, Error> {
        Ok(Self { host, origin: env.new_global_ref(origin)? })
    }
}

impl ByteOrigin for HostOrigin {
    fn source(&self) -> Arc<dyn ByteSource> {
        let source = attached(|env| {
            let source = env
                .call_method(
                    self.host.0.as_obj(),
                    jni_str!("newSource"),
                    jni_sig!("(Lcom/keitat/driveplayer/engine/ByteOrigin;)Lcom/keitat/driveplayer/engine/ByteSource;"),
                    &[JValue::Object(self.origin.as_obj())],
                )?
                .l()?;
            env.new_global_ref(source)
        });
        Arc::new(HostBytes { host: self.host.clone(), source })
    }
}

/// A Kotlin `ByteSource`, or why there is none.
struct HostBytes {
    host: Host,
    source: Result<Global<JObject<'static>>, HostError>,
}

impl HostBytes {
    fn source(&self) -> io::Result<&JObject<'static>> {
        match &self.source {
            Ok(source) => Ok(source.as_obj()),
            Err(error) => Err(io::Error::other(HostError {
                message: error.message.clone(),
                throwable: error
                    .throwable
                    .as_ref()
                    .and_then(|throwable| attached(|env| env.new_global_ref(throwable)).ok()),
            })),
        }
    }
}

impl ByteSource for HostBytes {
    fn open(&self) -> io::Result<u64> {
        let source = self.source()?;
        let size = attached(|env| {
            let signature = jni_sig!("(Lcom/keitat/driveplayer/engine/ByteSource;)J");
            env.call_method(self.host.0.as_obj(), jni_str!("openBytes"), signature, &[JValue::Object(source)])?.j()
        });
        size.map_err(io::Error::other)?.try_into().map_err(|_| io::Error::other("the size of the bytes is negative"))
    }

    fn read_at(&self, position: u64, buffer: &mut [u8]) -> io::Result<usize> {
        let source = self.source()?;
        let read = attached(|env| {
            // SAFETY: `buffer` stays where it is during the call, and `ByteSource.readAt` is told not to keep what it is
            // given.
            let bytes = unsafe { env.new_direct_byte_buffer(buffer.as_mut_ptr(), buffer.len())? };
            env.call_method(
                self.host.0.as_obj(),
                jni_str!("readBytes"),
                jni_sig!("(Lcom/keitat/driveplayer/engine/ByteSource;JLjava/nio/ByteBuffer;)I"),
                &[JValue::Object(source), JValue::Long(position as i64), JValue::Object(&bytes)],
            )?
            .i()
        });
        let read = read.map_err(io::Error::other)?;
        usize::try_from(read)
            .ok()
            .filter(|read| *read <= buffer.len())
            .ok_or_else(|| io::Error::other("more bytes were read than asked for, or fewer than none"))
    }

    fn cancel(&self) {
        if let Ok(source) = self.source() {
            let _ = attached(|env| {
                let signature = jni_sig!("(Lcom/keitat/driveplayer/engine/ByteSource;)V");
                env.call_method(self.host.0.as_obj(), jni_str!("cancelBytes"), signature, &[JValue::Object(source)])
                    .map(|_| ())
            });
        }
    }
}

impl Drop for HostBytes {
    fn drop(&mut self) {
        if let Ok(source) = &self.source {
            let _ = attached(|env| {
                let signature = jni_sig!("(Lcom/keitat/driveplayer/engine/ByteSource;)V");
                env.call_method(
                    self.host.0.as_obj(),
                    jni_str!("closeBytes"),
                    signature,
                    &[JValue::Object(source.as_obj())],
                )
                .map(|_| ())
            });
        }
    }
}

/// The Kotlin `AudioOutput` that the bridge has.
pub struct HostOutput(pub Host);

impl AudioOutput for HostOutput {
    fn spec(&mut self) -> Result<StreamSpec, OutputError> {
        let mut spec = [0; 3];
        attached(|env| {
            let values = env.call_method(self.0.0.as_obj(), jni_str!("outputSpec"), jni_sig!("()[J"), &[])?.l()?;
            env.cast_local::<JLongArray>(values)?.get_region(env, 0, &mut spec)
        })
        .map_err(OutputError::new)?;
        let [sample_rate, channels, latency] = spec.map(|value| value.max(0) as u64);
        Ok(StreamSpec {
            sample_rate: sample_rate.try_into().map_err(OutputError::new)?,
            channels: channels.try_into().map_err(OutputError::new)?,
            latency: std::time::Duration::from_nanos(latency),
        })
    }

    fn open(&mut self, sound: SoundSource) -> Result<Box<dyn AudioStream>, OutputError> {
        // The Kotlin `SoundSource` owns it from here on, and hands it back to `native::release_sound`.
        let sound = Box::into_raw(Box::new(Mutex::new(sound)));
        let stream = attached(|env| {
            let stream = env
                .call_method(
                    self.0.0.as_obj(),
                    jni_str!("openStream"),
                    jni_sig!("(J)Lcom/keitat/driveplayer/engine/AudioStream;"),
                    &[JValue::Long(sound as i64)],
                )?
                .l()?;
            env.new_global_ref(stream)
        });
        Ok(Box::new(HostStream { host: self.0.clone(), stream: stream.map_err(OutputError::new)? }))
    }
}

/// A Kotlin `AudioStream`.
struct HostStream {
    host: Host,
    stream: Global<JObject<'static>>,
}

impl HostStream {
    /// Has the bridge do one of the things an `AudioStream` does, by the number it has there.
    fn operate(&self, operation: i32) -> Result<(), OutputError> {
        attached(|env| {
            env.call_method(
                self.host.0.as_obj(),
                jni_str!("operateStream"),
                jni_sig!("(Lcom/keitat/driveplayer/engine/AudioStream;I)V"),
                &[JValue::Object(self.stream.as_obj()), JValue::Int(operation)],
            )
            .map(|_| ())
        })
        .map_err(OutputError::new)
    }
}

const START: i32 = 0;
const STOP: i32 = 1;
const FLUSH: i32 = 2;
const CLOSE: i32 = 3;

impl AudioStream for HostStream {
    fn start(&mut self) -> Result<(), OutputError> {
        self.operate(START)
    }

    fn stop(&mut self) -> Result<(), OutputError> {
        self.operate(STOP)
    }

    fn flush(&mut self) -> Result<(), OutputError> {
        self.operate(FLUSH)
    }
}

impl Drop for HostStream {
    fn drop(&mut self) {
        let _ = self.operate(CLOSE);
    }
}
