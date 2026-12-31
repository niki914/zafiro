# セキュリティとプライバシー：モデルへ送る前のローカルマスキングと Shell コマンドの承認

> Zafiro はローカル優先アーキテクチャを採用し、会話と設定はデフォルトでデバイス上の Room データベースとサンドボックスに保存されます。クラウドアカウントへの紐付けは強制しません。データと実行という二つのリスク面において、Zafiro はそれぞれ「大規模モデル API へ送る前のローカル機密データのマスキング」と「4 つのモードを持つ Shell コマンド承認ポリシー」を提供し、実際のツール権限をエージェントに渡すときも境界が明確で制御可能になるようにしています。

## 一、モデルへ送る前のローカル機密データのマスキング

BYOK モードにおける最大のプライバシー上の懸念の一つは、ログを貼り付けたり、Shell を実行したり、設定ファイルを読み込んだりするときに、うっかり API キー、Token、電話番号、社内ネットワークアドレスを上流の大規模モデルサービス事業者に送ってしまうことです。

Zafiro は、毎回のリクエストをシリアライズしてモデル API に送る前に（`MaskingHook` / `SessionMasker`）、デバイス上で送信予定の履歴全体に対してマスキングスキャンを実行します。

- **送信テキスト面の全てをカバー**：あなたのユーザー入力をスキャンするだけでなく、アシスタントの履歴テキスト、ツール呼び出しパラメータ（`ToolCall`）、およびツールが返す成功と失敗の出力（`ToolResult`）もカバーします；
- **セッション単位の安定なプレースホルダ**：検出された機密文字列は、種類を示すタグと連番を付けたプレースホルダに置き換えられます（同じ機密テキストは同一セッション内では同じプレースホルダに対応付けられるので、モデルは前後でその文字列が何を指しているかを引き続き理解できます）。スマートフォン上に保存された元の会話内容は損なわれません；
- **内蔵ルール＋カスタムルール**：デフォルトで内蔵の `API_KEY` ルールが有効になっており（`sk-[a-zA-Z0-9_-]{20,}` に自動的に一致します）。いつでも任意の文字列や正規表現のルールを追加して、電話番号、メールアドレス、私的なドメイン、個人用 Token のプレフィックスなどの機密情報を遮断できます。

## 二、Shell 実行ポリシーと高リスクコマンドの遮断

Zafiro の Shell ツールは通常ユーザー（user）、Shizuku、Root という 3 つの権限で動くため、モデルが誤って破壊的なコマンドを実行するのを避けなければなりません。Zafiro はカスタマイズ可能な**実行ルール（Execution Rules）**を提供し、各ルールは四種の実行モードに設定できます。

| モード | 挙動の説明 |
|---|---|
| `CONFIRM` | コマンドの実行を一時停止し、ポップアップで人による確認を求めます。拒否をタップすれば現在のターンは直ちに終了します。音声アシスタントのような確認画面のないホスト側では、そのコマンドはそのまま拒否され、勝手に実行されることはありません |
| `ALWAYS` | 命中すれば無条件に遮断し、モデルによるこの種のコマンドの実行を徹底的に禁止します |
| `LOCKED_ONLY` | スマートフォンがロック画面状態のときだけ遮断し、専ら無人運用のバックグラウンドタスクの誤操作を防ぎます |
| `DISABLED` | そのルールを一時的に無効化します |

**デフォルト内蔵の高リスク防護ルール**（出荷時に `CONFIRM` モードで有効化済み）は、以下の高リスクコマンドパターンをカバーします。

- `rm -rf`（分割表記、長いパラメータ `--recursive --force` の組み合わせを含む）
- `mkfs`、`dd`
- `pm uninstall`、`cmd package uninstall`
- `su`、`setprop`、`reboot`

## 三、高権限能力の明示的な境界と承認の保護

マスキングと Shell ルール以外にも、Zafiro は、重要な高権限の入口のいくつかでも明確に区切りを設けています。

- **初回の高権限操作の確認**：[Phone-Use](https://github.com/niki914/zafiro/blob/main/docs/android/ja/virtual-display-phone-use.md) の初回有効化と [動的 Hook](https://github.com/niki914/zafiro/blob/main/docs/android/ja/ai-xposed-dynamic-hooks.md) スイートの初回作成の前には、いずれも明確な一度きりのユーザー同意が求められます；
- **システムプロセスのハード除外**：動的 Hook は `uid < 10000` のシステムプロセスには決してロードされず、コールバック異常用のサーキットブレーカーも内蔵されています；
- **CodeMode は承認を迂回しない**：[CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/ja/codemode-token-optimization.md) の QuickJS サンドボックス経由のブリッジで呼び出されるいかなるツールも、引き続き現在のセッションの権限とコマンド承認コンテキストを完全に継承します；
- **MCP Server のネットワーク認証と防護**：ローカル [MCP Server](https://github.com/niki914/zafiro/blob/main/docs/android/ja/two-way-mcp.md) を有効にすると Bearer Token 検証に対応し、`127.0.0.1` に束縛すると DNS Rebinding 防護が自動的に有効になり、`codemode` を対外公開する前には明示的なリスク警告を表示します；
- **バックアップはデフォルトでキーを剥離**：[`.zafiro` バックアップ](https://github.com/niki914/zafiro/blob/main/docs/android/ja/backup-and-restore.md) をエクスポートする際、モデル API キー、カスタムリクエストヘッダ、MCP 認証情報はデフォルトで全て剥離され、バックアップファイルの拡散によるキーの漏洩を防ぎます。

---

### 関連ドキュメント

- [ローカルバックアップと機種変更時の移行](https://github.com/niki914/zafiro/blob/main/docs/android/ja/backup-and-restore.md) — `.zafiro` バックアップのキー剥離機構と 8 グループを確認する
- [双方向 MCP](https://github.com/niki914/zafiro/blob/main/docs/android/ja/two-way-mcp.md) — MCP Server の認証と公開面のコントロールを確認する
- [動的 Hook：スマートフォン上で Xposed モジュールを直接書いてコンパイルし、デバッグする](https://github.com/niki914/zafiro/blob/main/docs/android/ja/ai-xposed-dynamic-hooks.md) — システムプロセスの除外とサーキットブレーカー機構を確認する
- [なぜ Zafiro なのか](https://github.com/niki914/zafiro/blob/main/docs/android/ja/why-zafiro.md) — 権限の階段の全体像を確認する
