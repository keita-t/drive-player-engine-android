# セットアップと検証

## 必要なもの

| もの | 用途 |
|---|---|
| Rust 1.96 以降と、その target `aarch64-linux-android` | native のビルド。`rustup target add aarch64-linux-android` で加える |
| Android SDK（platform 37.1、build-tools）と NDK | AAR のビルド |
| JDK 17 以降 | Gradle |
| C コンパイラ、`make`、`curl` | FFmpeg のビルド。詳細は[エンジンのセットアップ](https://github.com/keita-t/drive-player-engine-core/blob/main/docs/setup/README.md) |

SDK の場所は、環境変数 `ANDROID_HOME` か、`local.properties` の `sdk.dir` で指定する。NDK は SDK の中の最も新しい版を使う。別の版を使う
場合は `ANDROID_NDK_HOME` で指定する。

## エンジンの用意

`build.sh` が、`engine.properties` の版のエンジンを `.local_build/engine` に用意する。

エンジンと同時に開発するときは、手元の checkout を `local.properties` に書く。`.local_build/engine` がその checkout への link になり、変更が
そのまま使われる。

```properties
engine.dir=../drive-player-engine
```

ビルドの結果は、どちらの場合もこのリポジトリの中に入る（FFmpeg は `.local_build/engine-build`、Rust は `native/target`）。エンジンの checkout には
何も書き込まない。

版を上げるときは、`engine.properties` の `ENGINE_REVISION` を、公開されている commit に書き換える。

## コマンド

| コマンド | 内容 |
|---|---|
| `./build.sh test` | Kotlin の API と JNI のテスト。このマシンの JVM で、本物のエンジンを動かす。音は鳴らない |
| `./build.sh aar` | native と AAR をビルドし、`.local_build/repository` に publish する |
| `./build.sh coverage` | `test` と同じテストが通った行を、Kotlin（JaCoCo）と Rust（`native/`）の両方で数え、`.local_build/coverage` に書く。Rust の component `llvm-tools` が要る |
| `./build.sh check` | Rust と Kotlin の静的検査、端末用テストのコンパイル、文書のリンクの検査。`test` か `aar` の後に実行する |
| `./build.sh device-test` | `AudioTrackOutput` のテスト。接続した端末に test 用アプリを入れ、**音を鳴らす** |
| `./build.sh switch-test [秒数] [音量]` | 出力先の切り替えを、人が聞いて確かめる（[手順](#出力先の切り替えを確かめる)）。既定は 60 秒、音量 1。**音を鳴らす** |

`aar` は、同梱するライブラリが互いに揃っていることと、16 KiB page の端末で読み込める配置であることも確かめる。

## テストの範囲

| テスト | 保証すること |
|---|---|
| `library/src/test` の `TrackClockTest` | 端末が述べる時刻のうち、信じてよいものだけから、音が聞こえる時刻を求める |
| `library/src/test` の `PlayerEngineTest` | 操作と通知が JNI を往復して正しく届く。アプリの例外が同じ object で戻る。不要になった入力が一度だけ取り消され、閉じられる |
| `library/src/androidTest` の `AudioTrackOutputTest` | 実際の端末で、曲が長さどおりに始まり、続き、終わる。位置が実時間で進み、一時停止と seek が効く |

再生そのものの正しさ（ギャップレス、位置、形式）は、エンジンのテストが保証する。

### 出力先の切り替えを確かめる

音が飛んだか、繰り返したかは、聞かないと分からない。`./build.sh switch-test` は「ドレミファソラシド」を 1 音 0.5 秒で繰り返す。鳴っている間に
イヤホンを抜き差しし、Bluetooth の機器をつないで、音階を聞く。

| 聞こえ方 | 意味 |
|---|---|
| 音階が一つ抜ける、拍が詰まる | 音が飛んだ |
| 同じ音が二度続く | 音を繰り返した |
| 間が空いてから、次の音へ進む | 切り替えの間の無音。飛びも繰り返しもない |

画面には、開始からの秒数とともに、つないだ機器と外した機器、ストリームの開き直し、30 ms 以上の位置の飛び、60 ms 以上の位置の停止が出る。
鳴り始めに 50 ms ほど飛ぶのは、遅延の見積もりを端末の値に直すためで、正常である。`device-test` では、このテストは実行されない。

## CI

`main` への push と Pull Request ごとに、GitHub Actions（[build.yml](../../.github/workflows/build.yml)）が `test`、`aar`、`check` を実行する。
エンジンは `engine.properties` の版を使う。できた AAR は、ライセンス本文と FFmpeg の構成の記録とともに、実行結果の artifact
`engine-android` から取得できる。

カバレッジは [coverage.yml](../../.github/workflows/coverage.yml) が測り、[Codecov](https://app.codecov.io/github/keita-t/drive-player-engine-android)
へ送る。判定は参考として表示するだけで、CI の成否には影響しない。送信には、リポジトリの secret `CODECOV_TOKEN` を使う。エンジンの
カバレッジはエンジン側で測る。

CI に端末はないため、`device-test` は含まない。端末でしか動かない `AudioTrackOutput` と `AndroidOrigins` は、カバレッジでは 0 % になる。
`AudioTrackOutput` を変えたときは、手元で実行する。

Rust と NDK の版は workflow の冒頭で固定している。上げるときは、両方の workflow を書き換える。
