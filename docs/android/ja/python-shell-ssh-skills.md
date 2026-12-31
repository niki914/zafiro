# デバイス上の Python、Shell、SSH と Skills 拡張

> Zafiro は Android スマートフォン上に、独立プロセスの Python 3 ランタイム（Chaquopy）、3 つの権限レベルで動く Shell、Doze に強い SSH クライアント、ワークスペースのファイル読み書きツール、Py-Meta-Tool によるカスタムツールの作成、および必要に応じて読み込む Skills の仕組みを内蔵しています。リモートのクラウドサンドボックスに依存せず、デバイス上でスクリプトの実行、ツールの自己拡張、リモートサーバー操作を完結できます。

## ネイティブ Python 3 と Py-Meta-Tool：エージェント自身がツールを作り、当ターンで直ちに呼び出せる

多くのモバイル AI クライアントの「コード能力」は、スクリプトをクラウドサンドボックスに送って実行する必要があり、ローカルファイルにも触れられず、長期的に使える能力として蓄積することもできません。Zafiro はスマートフォン上で直接 Python を実行します。

- **独立プロセスで Python 3 を実行**：Chaquopy をベースに独立した Python プロセスで動作し、メインアプリと隔離されています。Root も、Termux の追加設定も不要で、スマートフォン上でスクリプトを実行したり、ローカルファイルを処理したり、データを解析したりできます；
- **5 つの Seed Python ツールを標準搭載**：開梱直後から `web_search`（ウェブ検索）、`web_read`（ウェブ本文の抽出）、`download_file`（ファイルのダウンロード）、`install_apk`（APK のインストール）、`launch_wechat`（WeChat の起動）がプリセットされており、いずれも直接閲覧と修正が可能です；
- **Py-Meta-Tool による自己拡張機構**：繰り返し再利用が必要なタスク（例：特定形式の請求書の解析、内部 API の呼び出し、ローカルファイルの一括処理）に遭遇すると、エージェントは `py_meta_tools` を通じてそれを新しいカスタム Python ツールとして実装できます。**ツールが書き込まれて有効化された後、同じ会話ターンの中で直ちにランタイムに登録され（`ToolRegistrySynchronizer`）、直接呼び出し可能になります**；
- **CodeMode と MCP との連携**：
  - デフォルト有効な [CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/ja/codemode-token-optimization.md) の下では、すべてのカスタム Python ツールが自動的に折りたたんで登録され、リクエスト Schema のサイズを増やしません；
  - [MCP Server](https://github.com/niki914/zafiro/blob/main/docs/android/ja/two-way-mcp.md) を有効化すると、有効化済みのカスタム Python ツールを PC 上の Claude Code、Cursor などの Coding Agent に直接公開し、呼び出せるようにします。

## Shell、SSH とワークスペースファイルツール

| ツール能力 | 核心特性 | 権限要件 |
|---|---|---|
| **ローカル Shell** | **通常ユーザー（user）**、**Shizuku**、**Root** の三種の権限でコマンドを実行できます。[実行承認ルール](https://github.com/niki914/zafiro/blob/main/docs/android/ja/security-and-privacy.md)と組み合わせて高リスクコマンドの遮断や確認を行います | 通常ユーザーとして使う場合は特別な権限は不要です。Shizuku / Root にはそれぞれの認可が必要です |
| **SSH リモート接続** | 開発機、VPS、またはスマートフォン上の Termux に接続します。Android の休眠に対して **Doze / Idle 常時接続の最適化**を行い、長時間コマンドでも切断されにくくなっています。常時接続を有効にするとバッテリー最適化の除外をリクエストできます | ネットワークと自ら設定した SSH 認証情報（Root 不要） |
| **ワークスペースのファイル読み書き** | `write` / `edit` ツールを内蔵し、スクリプト、設定、ログ、および動的 Hook の Java ソースツリーの管理に使います | アプリのサンドボックス内にあるワークスペースでは特別な権限は不要です |
| **ランタイム環境変数の注入** | 設定でカスタム環境変数とコンテキストの注入を維持でき、毎回の会話でサーバーアドレスやパスなどの固定情報を繰り返し貼り付ける必要がありません | 特殊な権限なし |

## Skills の仕組み：必要に応じて読み込み、GitHub から直接インストールできる

あらゆる分野の長文の操作説明をすべてグローバルな System Prompt に入れてしまうと、トークンの無駄になるだけでなく、互いに邪魔し合います。Zafiro は必要に応じて読み込む **Skills** の仕組み（`load_skill`）を採用し、端末上の Skill ファイルの変更をリアルタイムに監視し、入力欄で `/` と入力すればすぐに呼び出せます。

内蔵 **7 個の Seed Skills**：

| 内蔵 Skill | 担当するワークフロー |
|---|---|
| `phone-use` | 仮想ディスプレイ優先の画面操作規範（セマンティックツリー優先、スクリーンショットによるフォールバック、誤操作防止と状態の検証） |
| `browser-use` | 横向き画面の仮想ディスプレイの中で Chrome を駆動して対話型ウェブ閲覧とフォーム操作を行う |
| `app-patch` | 動的 Hook の閉ループフロー（スイート作成 → Java 8 を書く → ECJ で DEX をコンパイル → 仮想ディスプレイでコールドスタート検証） |
| `termux` | Termux ターミナル環境との連携操作 |
| `skill-creator` | 規範に適合した新しいカスタム Skill の執筆を支援する |
| `install-skill-from-github` | GitHub リポジトリから直接コミュニティ Skill を取得してインストールする |
| `zafiro-config` | Zafiro 自身の設定の閲覧と調整を支援する |

---

### 関連ドキュメント

- [CodeMode とコンテキスト管理](https://github.com/niki914/zafiro/blob/main/docs/android/ja/codemode-token-optimization.md) — カスタムツールが QuickJS サンドボックスの中でどうチェーン組み合わせて実行されるか
- [双方向 MCP](https://github.com/niki914/zafiro/blob/main/docs/android/ja/two-way-mcp.md) — スマートフォン上のカスタム Python ツールを PC 側 Coding Agent に公開する
- [セキュリティとプライバシー](https://github.com/niki914/zafiro/blob/main/docs/android/ja/security-and-privacy.md) — Shell の三態権限と高リスクコマンドの遮断ルールを確認する
- [ローカルバックアップと機種変更時の移行](https://github.com/niki914/zafiro/blob/main/docs/android/ja/backup-and-restore.md) — カスタム Python ツールと Skills がどうパッケージ化して移行されるか確認する
