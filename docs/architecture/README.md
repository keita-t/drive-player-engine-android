# アーキテクチャ概要

このリポジトリは、Rust のエンジンを Android の標準 API だけで使えるようにする薄い層である。再生の順序、時刻、ギャップレスの仕組みは
[エンジン](https://github.com/keita-t/drive-player-engine-core/blob/main/docs/architecture/README.md)が持ち、ここでは判断しない。

```mermaid
flowchart TB
    APP["アプリ"]
    subgraph AAR["このリポジトリの AAR"]
        API["PlayerEngine、EngineEvent、Snapshot<br/>Kotlin の API"]
        PORTS["ByteOrigin / ByteSource、AudioOutput / AudioStream<br/>アプリが差し込める口"]
        STD["FileOrigin、ContentOrigin、AudioTrackOutput<br/>Android 標準の実装"]
        NATIVE["Native.kt<br/>エンジンを呼ぶ"]
        BRIDGE["Bridge.kt<br/>エンジンから呼ばれる"]
        JNI["native/<br/>JNI の実装（Rust）"]
    end
    ENGINE["drive-player-engine<br/>中核と FFmpeg"]

    APP --> API --> NATIVE --> JNI --> ENGINE
    ENGINE --> JNI --> BRIDGE --> PORTS
    STD -. 実装 .-> PORTS
    APP -. 必要なら実装 .-> PORTS
```

| 場所 | 責務 |
|---|---|
| `library/` | Kotlin の API、Android 標準の入力と出力、AAR の構成 |
| `native/` | JNI の関数（`native.rs`）と、Kotlin への呼び出し（`host.rs`） |
| `build.sh` | エンジンの用意、native のビルド、AAR の作成、テスト |
| `engine.properties` | 使うエンジンの版 |

## Kotlin と Rust の境界

行き来の出入口は、方向ごとに一つずつにする。

- **Kotlin → Rust** は `Native` の関数だけを通る。例外は Kotlin 側へ投げ直し、Rust の panic が JVM を落とすことはない。
- **Rust → Kotlin** は `Bridge` の method だけを名前で呼ぶ。アプリが実装した `ByteSource` などは `Bridge` が呼ぶので、アプリの難読化で
  名前が変わってもよい。名前を保つ必要があるのは `Native` と `Bridge` だけで、`consumer-rules.pro` が指定する。

アプリのコードが投げた例外は、失った情報なしに戻る。`ByteSource` や `AudioOutput` が投げたものは、`EngineEvent.Failed` の `error.cause` に
同じ object として入る。`EngineObserver` が投げたものはアプリの誤りなので、そのスレッドの `UncaughtExceptionHandler` へ渡す。

Rust の object は Kotlin 側が address で持つ。`PlayerEngine` と `SoundSource` が lock で守り、手放した後に使われることはない。
`PlayerEngine.close` の後の呼び出しは、何もせずに戻る。

## 入力

`ByteSource` は、位置を指定してバイトを読む。`open` と `readAt` はエンジンのスレッドから呼ばれ、いくら待ってもよい。曲が不要になると、別の
スレッドから `cancel` が呼ばれる。ネットワークを待つ実装は、これに応えて待ちを終わらせる必要がある。

`ContentOrigin` は、provider が file descriptor を渡し、任意の位置を読める場合に使える。取得しながら渡す provider（pipe）では、長さが
分からないため失敗する。

## 出力

`AudioTrackOutput` は、端末のサンプルレート、stereo、32 bit 浮動小数点の `AudioTrack` で鳴らす。

- **AAudio ではなく `AudioTrack` を使う。** `AudioTrack` は、ヘッドホンの抜き差しや Bluetooth への切り替えに自動で追従し、電力を優先する
  大きな buffer の mode を持つ。AAudio は低遅延のためのもので、出力先が変わるたびに stream が切れる。
- **専用のスレッドが書き込む。** buffer（既定 0.5 秒）の半分ずつを渡し、残りの時間は `write` の中で眠る。
- **聞こえる時刻**は `AudioTrack.getTimestamp` から求める。鳴り始めの直後は端末が値を返さないため、端末が取り出した frame の数に、前に
  測った遅延（最初は 150 ms とみなす）を足して見積もる。その間だけ小刻みに書き込み、値が得られしだい切り替える。
  開始した時点から位置が進んでいない値は使わない。端末は、まだ何も鳴っていなくても、止まっている位置を「今」の時刻と組にして返すことが
  ある。これを信じると、鳴り始めを実際より早く知らせてしまう。この判断は `TrackClock` が持つ。
- **seek では `AudioTrack` を作り直す。** 中に残った古い音を確実に捨てるためである。
- **イコライザーなどの effect** は、`sessionId` に渡した audio session に付ける。

書き込みが失敗した場合は、エンジンに知らせて開き直す。そのとき、音が少し飛ぶか、少し繰り返すことがある。

## 含まないもの

- 音声フォーカス、`ACTION_AUDIO_BECOMING_NOISY`、`MediaSession`、foreground service
- 再生リスト、shuffle、repeat
- ネットワークからの読み取りと cache

## 関連文書

- [セットアップと検証](../setup/README.md)
- [TODO](../TODO.md)
