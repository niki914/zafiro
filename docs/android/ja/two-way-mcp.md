# 双方向 MCP：スマートフォンを外部 MCP サービスに接続し、実機を Coding Agent の MCP Server として公開する

> Zafiro は双方向 MCP（Model Context Protocol）を完全に実装しています。一方では MCP クライアントとして外部の HTTP/HTTPS MCP サービスに接続してスマートフォン側エージェントのツールセットを拡張し、他方では自身がステートレスな Streamable HTTP MCP Server（`/mcp`）を内蔵し、Android 実機の画面制御、システムツール、そして有効化したカスタム Python ツールを、PC 上の Claude Code、Cursor などの Coding Agent に直接公開できます。

## 1つ目の方向：スマートフォンを MCP クライアントとして外部サービスに接続する

Zafiro の設定では、自分で構築した MCP サービスもサードパーティ製の MCP サービスも、スマートフォン側の会話に直接組み込めます。

- **標準 HTTP 接続とカスタム認証**：サーバー名、`http://` または `https://` アドレス、および任意のカスタムリクエストヘッダ JSON（例：`{ "Authorization": "Bearer xxx" }`）を追加します；
- **ツール検出の事前準備と状態の表示**：入力欄にフォーカスしたときに MCP ツールの検出を自動で事前に行い、読み込み中や接続失敗の状態をランタイムコンテキストに明確に注入して、トラブルシューティングを助けます；
- **CodeMode と組み合わせてトークンを増やさない**：デフォルト有効な [CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/ja/codemode-token-optimization.md) の下では、外部 MCP が公開するすべてのツールが自動的に折りたたまれ、毎回のリクエストの `tools` Schema に詰め込まれません。本当に必要なときだけ BM25 経由で必要に応じて発見して呼び出します。ツール数が膨大な MCP サービスを複数マウントしても、Prompt Cache を崩すことはありません；
- **代表的な組み合わせシーン**：たとえば [動的 Hook](https://github.com/niki914/zafiro/blob/main/docs/android/ja/ai-xposed-dynamic-hooks.md) の執筆時に、スマートフォン側の Zafiro は MCP を通じて [REA](https://github.com/morluto/rea) や MT 管理者に内蔵の「APK MCP」に接続し、対象アプリの正確なクラス名とメソッドシグネチャを特定したうえで、スマートフォン上で Java の執筆、DEX へのコンパイル、仮想ディスプレイでの検証までを完了できます。

## 2つ目の方向：Android 実機を MCP Server として公開し、PC 側 Coding Agent に渡す

Zafiro には Ktor CIO ベースの**ステートレス Streamable HTTP MCP Server**（エンドポイントパス `/mcp`）が内蔵されており、スマートフォン自体を PC 側開発環境の実機周辺機器にできます。

### 具体的な使い方と解決する問題

PC 上で Claude Code、Cursor、その他 MCP 対応の Coding Agent を使って Android アプリを開発したり実機の不具合調査をしたりすると、エージェントはローカルコードの読み書きや単体テストの実行はできても、実際の画面とインタラクションの検証になると、結局、あなた自身がスマートフォンを手に取って操作し、スクリーンショットを撮ってダイアログに貼り戻すことになります。

Zafiro の MCP Server を有効化した後（LAN 経由、または `adb forward` によるポート転送）：

- **実機エンドツーエンド QA の閉ループ**：PC 上の Coding Agent が直接 `http://<host>:<port>/mcp` に接続し、必要に応じて公開した画面タップ／入力、スクリーンショット、アプリ起動、アプリ一覧の読み取り、Shell などのツールを呼び出して、自身で実機を操作しながら UI と業務フローを検証します；
- **カスタム Python ツールも一緒に公開**：Zafiro の中で [Py-Meta-Tool](https://github.com/niki914/zafiro/blob/main/docs/android/ja/python-shell-ssh-skills.md) を通じて書き、有効化したカスタム Python ツールも、MCP Server へ公開する項目にチェックを入れられます（サーバーは毎リクエスト前に有効化済みのカスタム Python ツールを動的にプリロードします）。スマートフォン専用のスクリプトをそのままデスクトップ側エージェントのワークフローに組み込めます。

## セキュリティ設計と境界

スマートフォンの能力をネットワークインターフェースとして開く際には、境界を明確にしなければなりません。Zafiro はサーバー側パイプラインにいくつかの防護を設けています。

| セキュリティ機構 | 実装の説明 |
|---|---|
| **デフォルト無効、項目ごとにチェック** | MCP Server はデフォルトでは起動しません。有効化後に、対外公開する内蔵ツールとカスタム Python ツールを手動でチェックします |
| **Bearer Token 認証** | Token を設定すると、Ktor リクエストパイプラインの最前段で `Authorization: Bearer <token>` が検証され、欠落または不一致の場合は直接 `401 Unauthorized` を返します |
| **DNS Rebinding 防護** | ループバックアドレス `127.0.0.1` に束縛する場合（例：`adb forward` と組み合わせて使うとき）、`enableDnsRebindingProtection` が自動的に有効になります |
| **ローカル権限と承認の迂回なし** | MCP 経由でトリガーされる呼び出しも、引き続き Zafiro のローカル権限体系と [Shell 実行ルールおよび機密データマスキング](https://github.com/niki914/zafiro/blob/main/docs/android/ja/security-and-privacy.md) に拘束されます |
| **`codemode` 公開時の二次リスク警告** | `codemode` ツールを対外公開しようとすると警告ポップアップが表示され、外部呼び出し元がサンドボックススクリプト経由で、個別には公開されていないローカルツールに間接的に到達できる可能性があることを提示します |
| **認証情報はデフォルトではバックアップに入らない** | 外部 MCP のカスタムリクエストヘッダとローカル MCP Server の Bearer Token は、[`.zafiro` バックアップ](https://github.com/niki914/zafiro/blob/main/docs/android/ja/backup-and-restore.md) をエクスポートする際、デフォルトで全て剥離されます |

---

### 関連ドキュメント

- [CodeMode とコンテキスト管理](https://github.com/niki914/zafiro/blob/main/docs/android/ja/codemode-token-optimization.md) — 複数 MCP の接続により低トークン消費をどう保つか
- [デバイス上の Python、Shell、SSH と Skills 拡張](https://github.com/niki914/zafiro/blob/main/docs/android/ja/python-shell-ssh-skills.md) — MCP に公開できるカスタム Python ツールの書き方
- [動的 Hook：スマートフォン上で Xposed モジュールを直接書いてコンパイルし、デバッグする](https://github.com/niki914/zafiro/blob/main/docs/android/ja/ai-xposed-dynamic-hooks.md) — 逆コンパイル MCP と組み合わせてパッチの閉ループを完成させる
- [セキュリティとプライバシー](https://github.com/niki914/zafiro/blob/main/docs/android/ja/security-and-privacy.md) — マスキングとコマンド承認機構を確認する
