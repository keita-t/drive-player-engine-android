# CLAUDE.md

AI エージェント向けの入口文書。
このファイルは導線専用とし、正本の説明は [docs/README.md](docs/README.md) 以下の文書群で管理する。

## 作業ルール

- 作業前の前提確認では、**必ずこのプロジェクトの [プロジェクト憲章](docs/project-charter.md) を最初に読む。**
- 実装を変更した場合は、テストと正本文書への影響を同じ変更内で確認する。文書の更新は
  [文書更新ルール](docs/DOCUMENTATION_UPDATE_RULES.md) に従う。
- 開発サイクルの自律的な実行を依頼された場合は、[開発サイクル](docs/DEVELOPMENT_CYCLE.md) を読み、
  依頼された対象と範囲について、調査から実装、検証、文書同期、完了条件の確認まで自律的に進める。
  対象が指定されていない場合や複数の作業単位を継続して扱う場合も、同文書の対象選定と終了条件に従う。

## AI エージェント汎用ルール

<!-- プロジェクトの作業ルールとは別に、このファイルを読む AI エージェントが守るべき汎用ルールがある場合はここに示す。 -->

現在汎用的なルールはありません。

## Read First

1. [docs/project-charter.md](docs/project-charter.md): 目的、不変条件、開発規約
2. [docs/README.md](docs/README.md): 文書導線とタスク別の読書順
3. [docs/DOCUMENTATION_UPDATE_RULES.md](docs/DOCUMENTATION_UPDATE_RULES.md): 文書の責務と更新方法
4. [docs/IMPLEMENTATION_REVIEW.md](docs/IMPLEMENTATION_REVIEW.md): 直近に完了した実装のレビュー用スナップショット
5. [docs/TODO.md](docs/TODO.md): backlog と未解決の設計課題。保留項目の確認・再検討には [docs/DEFERRED.md](docs/DEFERRED.md) を参照

必要な実装・運用リファレンスは [docs/README.md](docs/README.md) から辿る。
