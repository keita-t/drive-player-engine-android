# 直近実装のレビュー

## この文書の役割

このプロジェクトで直近に完了した一つの実装単位について、レビューに必要な事実、判断、残存要件を
短時間で照合するためのスナップショットである。

同じブランチや Pull Request の更新など、作業単位が同一の場合は既存の内容を修正・追記する。
新しい実装単位を完了した場合は、その実装単位のレビューで内容全体を置き換える。

この文書は changelog、作業日誌、現在仕様の正本ではない。現在仕様は `architecture/` と `setup/`、
着手対象と未解決の課題は [TODO](TODO.md)、実装を見送った項目は [保留記録](DEFERRED.md)、
将来も再利用する判断は [完了記録](RESOLVED.md)を参照する。
更新方法は[文書更新ルール](DOCUMENTATION_UPDATE_RULES.md#直近実装のレビュー更新)に従う。

実装: Android 標準の結合層の初版（Kotlin の API、JNI、`AudioTrack` 出力、AAR）

完了日: 2027-01-01

## 実装した事実

- Kotlin の `PlayerEngine` から、エンジンのすべての操作と通知を使える。操作は待たずに戻る（[アーキテクチャ](architecture/README.md)）。
- 入力は `FileOrigin`、`ContentOrigin` と、アプリが実装する `ByteSource`。出力は `AudioTrackOutput` と、アプリが実装する `AudioOutput`。
  依存するのは Android の標準 API と Kotlin の標準ライブラリだけである。
- アプリの `ByteSource` と `AudioOutput` が投げた例外は、`EngineEvent.Failed` の `error.cause` に同じ object で届く。
- `build.sh` が、エンジンと FFmpeg を含む arm64-v8a の AAR を作る。ライブラリが揃っていることと、16 KiB page での読み込み条件も確かめる。
- **検証:** `PlayerEngineTest` は、このマシンの JVM 上で本物のエンジンを動かし、8 件すべて成功した。二つに分けた曲が、JNI を通しても元どおりに
  つながる。AAR のビルド、Android lint、`clippy` が成功した。
- **実機での検証:** SH-02M（Android 11）で `AudioTrackOutputTest` の 4 件が成功した。曲は長さどおりに始まり、続き、終わり（誤差 60 ms 以内）、
  位置は実時間で進み、一時停止と seek が効く。端末側の再生の途切れ（underrun）は 0 回だった。
- **CI:** GitHub Actions が、固定した版のエンジンで AAR を作り、JVM 上のテストと静的検査を行う（[CI](setup/README.md#ci)）。端末のテストは
  含まない。
- この端末では、音が鳴るまで約 147 ms かかり、鳴り始めの直後はその値を端末が返さない。`AudioTrackOutput` は測った値を覚えて、次から使う。

## 判断

- エンジンからの呼び出しを `Bridge` に集めた。アプリの難読化が、JNI から呼ぶ名前に影響しないようにするためである。
- AAudio ではなく `AudioTrack` を使う。出力先の切り替えに自動で追従し、電力を優先する mode を持つためである。
- seek のたびに `AudioTrack` を作り直す。`flush` の後の counter の値が端末によって異なることへの備えである。
- エンジンは submodule にせず、`engine.properties` で版を固定して `build.sh` が取得する。DrivePlayer が自作ライブラリを取り込む方法に合わせた。
- 特定のアプリに固有の読み取りや、`MediaSession` などは含めない。

## 現実装の残存要件

- 出力を確かめたのは一つの端末だけで、出力先の切り替えと長時間の再生は試していない（[TODO](TODO.md)）。
- 最初に開く stream だけは、遅延の見積もり（150 ms）で始める。実際との差の分、鳴り始めの位置が一瞬止まるか進む。
