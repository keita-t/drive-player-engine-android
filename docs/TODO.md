# TODO

この文書は、このプロジェクトの着手中の作業、backlog、未解決の設計論点、追跡すべき懸念を集約する。
実装を見送った項目と将来の追加実装の余地は [保留記録](DEFERRED.md) で管理する。
現在の仕様や完了記録は置かない。編集権限と項目の移動規則は
[文書更新ルール](DOCUMENTATION_UPDATE_RULES.md#パーミッションルール)に従う。
実装単位を完了したときは、ここを整理した後に
[直近実装のレビュー](IMPLEMENTATION_REVIEW.md)を文書更新ルールに従って更新する。

## この文書の構造

- **In Progress**: 現在着手中の具体タスク。
- **Implementation Backlog**: 受け入れ条件が明確で、着手可能な具体タスク。
- **Unresolved Design Concerns**: まだ具体タスクに落ちていないアイデアや設計論点。
- **Points of Concern**: すぐには着手できないが、継続して追跡すべき懸念。

## 更新ルール

- 各項目には必要に応じて、備忘や情報の鮮度を示す `マーク: *要点*`、現在の対応状態を示す
  `Status`、判断や変更の根拠をたどるための `Trace` を記録する。日付を添えてもよい。
- 具体タスクに着手したら **In Progress** に移す。調査や判断によって具体化したタスクは、
  着手状況に応じて **Implementation Backlog** または **In Progress** に移す。
- 前提条件が整うまで追跡すべき懸念や未検証事項は **Points of Concern** に置き、確認できた範囲と残る確認事項を更新する。
- 実装を見送った項目は [保留記録](DEFERRED.md) へ移す。解決した項目は正本文書を同期して削除し、
  再利用価値のある結論を [完了記録](RESOLVED.md) へ移す。
- 定期的な開発サイクルにおける追加、更新、移動、完了項目の削除は通常作業として行ってよい。
  詳細な運用は [TODO の更新](DOCUMENTATION_UPDATE_RULES.md#todo-の更新) に従う。

以下の項目は記述例であり、内容に応じて自然な文章や箇条書きで記述できる。

## In Progress

<!--
### 着手中のタスク名

現在進めている変更の目的と期待する結果を記述する。

Acceptance:

- [x] 確認済みの受け入れ条件
- [ ] 残る実装・検証・文書更新

現在の進捗、残作業、作業を進めるために必要な判断を記述する。

Status: 実装中 / 検証中 / レビュー対応中（YYYY-MM-DD）
Related: [正本文書](architecture/README.md)
Trace: `issue-or-change-id`
-->

現在、着手中の項目はない。

## Implementation Backlog

<!--
### 成果が分かる項目名

解決する問題と期待する結果を記述する。
詳細な実装計画がある場合は、計画へのリンクを添える。

Acceptance:

- [ ] 完了を外部から確認できる条件
- [ ] 必要なテストと文書更新

Constraints:

- 守るべき制約、非目的、依存関係

Related: [正本文書](architecture/README.md)
Status: 未着手
Trace: `issue-or-change-id`
-->

現在、登録済みの項目はない。

## Unresolved Design Concerns

<!--
### 判断する論点

アイデアや問題提起、現在の構造、既知の事実、選択肢、判断基準を記述する。
判断後に具体タスクへ落とし込むための条件も記述する。

Status: 調査中 / 判断待ち / 前提待ち
Decision needed: 決定に必要な情報または権限
Related: [正本文書](architecture/README.md)
Trace: `issue-or-change-id`
-->

現在、登録済みの論点はない。

## Points of Concern

<!--
### 追跡すべき懸念

懸念の内容、現在の影響、確認済みの範囲、着手できない理由を記述する。
必要な環境が整ったときや次の全体検証で確認すべき事項を具体的に残す。

確認事項:

- [ ] 未確認の環境、条件、振る舞い
- [ ] 懸念を解消したと判断できる検証結果

マーク: *環境待ち（YYYY-MM-DD）*
Status: 追跡中
Related: [正本文書](architecture/README.md)
Trace: `issue-or-change-id`
-->

### 一時停止からの再開直後に、位置がしばらく動かない

`play` で再開してから、`AudioTrack` が次の書き込みを受け取るまで、エンジンは音が聞こえる時刻を知らされない。その間、`snapshot` の位置は
止まり（`advancing` は false）、その後に正しい位置へ飛ぶ。SH-02M では 0.25〜0.29 秒止まることがあった。一時停止の後も、端末の中に残った
約 0.15 秒の音が鳴り切るため、飛ぶ幅はその分だけ大きくなる。音は途切れない。

再開した時点の見積もりを、音を取り出さずにエンジンへ伝えられれば、止まる時間はなくなる見込みである。

確認事項:

- [ ] 長さ 0 の `SoundSource.fill` で時刻だけを伝えられるか、エンジンの契約として定める
- [ ] 再開から 0.1 秒以内に位置が進み始めることを、端末のテストで確かめる

Status: 追跡中（2027-01-01）
Related: [出力](architecture/README.md#出力)

### 一つの端末でしか出力を確かめていない

`AudioTrackOutput` は SH-02M（Android 11）の内蔵の出力で確かめた。`AudioTrack` の時刻の振る舞いは端末と出力先で異なりうる。

確認事項:

- [ ] Android 12 以降の端末で `./build.sh device-test` が成功する
- [ ] 再生中に Bluetooth やヘッドホンへ切り替えても、再生が続き、位置が音とそろう。音の飛びや繰り返しが気にならない。気になる場合の対応は
  [エンジンの TODO](https://github.com/keita-t/drive-player-engine-core/blob/main/docs/TODO.md) にある
- [ ] 画面を消した長時間の再生で、途切れない

Status: 追跡中（2027-01-01）
Related: [出力](architecture/README.md#出力)
