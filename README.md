# drive-player-engine-android

[![Build](https://github.com/keita-t/drive-player-engine-android/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/keita-t/drive-player-engine-android/actions/workflows/build.yml?query=branch%3Amain)
[![Coverage](https://codecov.io/github/keita-t/drive-player-engine-android/graph/badge.svg?branch=main)](https://app.codecov.io/github/keita-t/drive-player-engine-android)
[![License](https://img.shields.io/github/license/keita-t/drive-player-engine-android)](LICENSE)

音声再生エンジン [drive-player-engine](https://github.com/keita-t/drive-player-engine-core) を Android アプリから使うための結合層です。
Kotlin の API、エンジンとの橋渡し（JNI）、`AudioTrack` による音声出力を、一つの AAR にまとめます。

依存するのは Android の標準 API だけです。特定のアプリ、Media3、DI の仕組みは前提にしません。

## 使い方

```kotlin
val engine = PlayerEngine(AudioTrackOutput()) { event ->
    when (event) {
        // 曲が鳴り始めたら、その次を決める。隙間なく続く
        is EngineEvent.Started -> playlist.after(event.playing)?.let { engine.setNext(event.playing, it) }
        is EngineEvent.Failed -> Log.w(TAG, "再生できません", event.error)
        else -> Unit
    }
}
engine.load(ContentOrigin(contentResolver, uri))

val snapshot = engine.snapshot()        // いまの位置、長さ、状態
engine.seek(snapshot.playing!!, 90.seconds)
engine.close()
```

通知はエンジンのスレッドに届きます。どの操作も待たずに戻るので、main thread からも通知の中からも呼べます。

| 音源 | 使うもの |
|---|---|
| ファイル | `FileOrigin` |
| `content://` などの URI | `ContentOrigin` |
| それ以外（ネットワーク、独自の cache など） | `ByteOrigin` と `ByteSource` をアプリで実装する |

音声フォーカス、`MediaSession`、foreground service はアプリの方針なので、含みません。対応形式は
[エンジンの文書](https://github.com/keita-t/drive-player-engine-core/blob/main/docs/architecture/media.md#対応形式)を参照してください。

## ビルド

```bash
./build.sh aar     # .local_build/repository に Maven 形式で出力する
```

```kotlin
// 使う側の build.gradle.kts
implementation("com.keitat.driveplayer:engine-android:0.1.0")
```

準備と検証は[セットアップと検証](docs/setup/README.md)にあります。Android 8.0（API 26）以降の arm64-v8a で動きます。

## ライセンス

[GNU Lesser General Public License 2.1](LICENSE) またはそれ以降の版です。

AAR は、エンジンと JNI（`libdrive_player_engine_jni.so`）、FFmpeg（`lib*-dpe.so`）を、どちらも LGPL 2.1 以降の共有ライブラリとして含みます。
配布するアプリは、ライセンス本文と、対応するソースの入手方法を示してください。FFmpeg の構成と取得元は
[エンジンの文書](https://github.com/keita-t/drive-player-engine-core/blob/main/docs/architecture/media.md#ライセンス)にあります。

## 開発者向けドキュメント

- 規約と作業前の確認事項: [プロジェクト憲章](docs/project-charter.md)
- 構造と約束: [アーキテクチャ](docs/architecture/README.md)
- ビルドとテスト: [セットアップと検証](docs/setup/README.md)
- 正本文書の一覧: [文書案内](docs/README.md)
