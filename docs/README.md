# 文書案内

`docs/` には、このプロジェクトの開発と運用に必要な正本文書を置く。
作業を始める前に、最初に [プロジェクト憲章](project-charter.md) を確認する。

## 推奨する読書順

1. [プロジェクト憲章](project-charter.md) — 目的、不変条件、開発規約
2. [セットアップと検証](setup/README.md) — 開発環境、ビルド、テストの入口
3. [文書更新ルール](DOCUMENTATION_UPDATE_RULES.md) — 文書の配置と更新方法
4. [直近実装のレビュー](IMPLEMENTATION_REVIEW.md) — 最後に完了した実装の事実、判断、残存要件
5. [TODO](TODO.md) — 着手対象と設計上の懸念。見送った項目は [保留記録](DEFERRED.md) を参照
6. [アーキテクチャ概要](architecture/README.md) — 境界、依存方向、主要データフロー

自律的な実行が必要な場合:

- [開発サイクル](DEVELOPMENT_CYCLE.md#自律的に実行する場合) — 調査、実装、検証、文書同期、完了条件

## タスク別の導線

最初に [プロジェクト憲章](project-charter.md) を確認し、作業の目的に応じて次の文書を参照する。

| タスク | 主な参照先 |
|---|---|
| 実装・不具合修正 | [文書更新ルール](DOCUMENTATION_UPDATE_RULES.md)、[アーキテクチャ概要](architecture/README.md)、[セットアップと検証](setup/README.md) |
| 自律的な開発サイクルの実行 | [開発サイクル](DEVELOPMENT_CYCLE.md#自律的に実行する場合)、[TODO](TODO.md)、[文書更新ルール](DOCUMENTATION_UPDATE_RULES.md) |
| 構造・仕様の確認、設計変更 | [アーキテクチャ概要](architecture/README.md)、[未解決の設計論点](TODO.md#unresolved-design-concerns)、[完了記録](RESOLVED.md) |
| 開発環境の準備・ビルド・テスト・運用 | [セットアップと検証](setup/README.md) |
| 直近変更のレビュー・指摘への対応 | [直近実装のレビュー](IMPLEMENTATION_REVIEW.md)、[アーキテクチャ概要](architecture/README.md)、[セットアップと検証](setup/README.md)。自律実行時は[差分レビュー](DEVELOPMENT_CYCLE.md#5-検証リファクタリング差分レビューを行う) |
| 着手中の作業・backlog・追跡すべき懸念の管理 | [TODO](TODO.md)、[TODO の更新](DOCUMENTATION_UPDATE_RULES.md#todo-の更新) |
| 実装の見送り・再検討 | [保留記録](DEFERRED.md)、[TODO](TODO.md)、[保留記録の更新](DOCUMENTATION_UPDATE_RULES.md#保留記録の更新) |
| 実装完了時の文書とレビュー記録の更新 | [文書更新ルール](DOCUMENTATION_UPDATE_RULES.md)、[直近実装のレビュー更新](DOCUMENTATION_UPDATE_RULES.md#直近実装のレビュー更新)、[直近実装のレビュー](IMPLEMENTATION_REVIEW.md) |
| 解決済みの設計判断の参照・整理 | [完了記録](RESOLVED.md)、[完了記録の更新](DOCUMENTATION_UPDATE_RULES.md#完了記録の更新) |
| 文書の追加・整理 | [配置と記述](DOCUMENTATION_UPDATE_RULES.md#配置と記述)、[文書検証](DOCUMENTATION_UPDATE_RULES.md#検証) |
| 既存プロジェクトへの導入 | [フレームワーク導入依頼](../prompts/adoption.md) |

## 管理文書

| 文書 | 責務 |
|---|---|
| [文書案内](README.md) | 文書全体の入口、読書順、タスク別導線 |
| [プロジェクト憲章](project-charter.md) | プロジェクト固有の方針、不変条件、規約の自由記述 |
| [開発サイクル](DEVELOPMENT_CYCLE.md) | 調査、実装、検証、文書同期、完了条件 |
| [文書更新ルール](DOCUMENTATION_UPDATE_RULES.md) | 文書の責務、配置、権限、検証方法 |
| [直近実装のレビュー](IMPLEMENTATION_REVIEW.md) | 直近に完了した実装単位の最新状態をレビューするスナップショット |
| [TODO](TODO.md) | 着手中の作業、実装 backlog、未解決の設計課題、追跡すべき懸念 |
| [保留記録](DEFERRED.md) | 実装を見送った項目と将来の追加実装の余地 |
| [完了記録](RESOLVED.md) | 将来の判断に再利用できる解決済み論点 |

## リファレンス

| 配置 | 責務 |
|---|---|
| [architecture/](architecture/README.md) | 現在の実装構造、境界、振る舞い |
| [setup/](setup/README.md) | セットアップ、開発コマンド、運用手順 |
| [prompts/](../prompts/README.md) | 導入や保守のために人間が明示的に使用する依頼テンプレート |

## 文書の役割

- 現在の実装構造と振る舞いは `architecture/` に、開発者が再現可能であるべき手順は `setup/` に記述する。
  それぞれの README を入口とし、プロジェクトの実態に合わせて本文や詳細文書へのリンクを自由に追加する。
- 着手中の作業、具体的な backlog、未解決の設計論点、追跡すべき懸念は [TODO](TODO.md) に集約する。
- 実装を見送った項目や既存実装に対する将来の追加実装の余地は [保留記録](DEFERRED.md) に集約する。
- 直近に完了した実装の事実、判断、残存要件は
  [直近実装のレビュー](IMPLEMENTATION_REVIEW.md)へ実装単位に応じて修正・追記、または置き換えによって反映する。
- 解決済み論点のうち、今後も有用な判断だけを [完了記録](RESOLVED.md) に集約する。
- リポジトリ直下の `AGENTS.md` と `CLAUDE.md` は、この文書群への入口として扱う。
- 新しい常設文書を追加した場合は、対応する入口や親文書から案内し、この文書からたどれるようにする。
  新たな文書区分を設けた場合は、この一覧と[文書更新ルール](DOCUMENTATION_UPDATE_RULES.md)を同じ変更内で更新する。
