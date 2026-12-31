# よくある質問（FAQ）

> ここでは Zafiro についてよく寄せられる質問にまとめてお答えします。Zafiro とは何か、Root が必要か、スマートフォン上で直接 Xposed / LSPosed モジュールを書いてデバッグできるか、バックグラウンド仮想ディスプレイとメーカー製のクローズドな AI フォンのような方式との違い、CodeMode がどうトークンを節約するか、Breeno と XiaoAi をどう置き換えるか、そしてプライバシーは守られるかどうかとローカルバックアップの方法についてです。

## Zafiro とは何ですか？普通の AI チャットアプリと何が違いますか？

Zafiro はオープンソースの Android 向け BYOK（Bring Your Own Key）AI エージェントです（MIT ライセンス、Android 8.0+ 対応）。普通のチャットアプリは質問応答しかできませんが、Zafiro はスマートフォン上で動作するエージェント実行環境です。バックグラウンド仮想ディスプレイ経由で他のアプリを自動操作でき（Phone-Use）、ローカルで Python 3 / Shell / SSH を実行でき、CodeMode を通じて複数ツール呼び出しのトークン消費を下げ、MCP に双方向対応し、Root + LSPosed / LSPatch / NPatch 環境では Xposed モジュールを直接書いてデバッグし、システム音声アシスタントを置き換えられます。詳しくは[なぜ Zafiro なのか](https://github.com/niki914/zafiro/blob/main/docs/android/ja/why-zafiro.md)を参照してください。

## Zafiro に Root が必要ですか？Root なしでどの機能が使えますか？

Root がなくても、核心機能の大部分を使うことができます。いかなる特殊権限もなしに、複数モデルの BYOK 対話、CodeMode、ローカル Python 3 と Py-Meta-Tool、Skills、ローカルメモリ、機密データのマスキング、双方向 MCP、SSH、グローバルなテキスト選択ショートカット操作、アプリ内 Web プレビュー、`.zafiro` バックアップが使えます。アクセシビリティサービスを有効にすればメインディスプレイで Phone-Use を使え、Shizuku または Sui（いずれも Root 不要）を設定すればバックグラウンド仮想ディスプレイの Phone-Use が解放されます。Root + LSPosed が必要なのは、**動的 Hook（Xposed モジュール執筆）**、**音声アシスタント置換**、**Root 権限での Shell** だけです。詳しくは[なぜ Zafiro なのか](https://github.com/niki914/zafiro/blob/main/docs/android/ja/why-zafiro.md)を参照してください。

## 本当に Xposed モジュールを書ける AI エージェントがあるのですか？Zafiro はどうやっているのですか？

できます。これこそが Zafiro の動的 Hook（Dynamic Hooks）能力です。自然言語で要件を伝えた後（例：あるアプリの起動時広告を遮断する、メソッド呼び出し時の引数を記録する）、エージェントは管理された Java 8 インターフェースに向けて複数ファイルの Hook コードを書き、スマートフォン上で ECJ によって DEX にコンパイルして対象アプリに書き込み、Shizuku／Root を使って対象アプリをコールドスタートし、バックグラウンド仮想ディスプレイの中でエージェント自身が起動してテストし、構造化されたランタイムイベント（`BOOT` / `HOOK_OK` / `RUNTIME_ERR`）を読んで有効になっているかを確認します。作業全体を通して PC は一切不要で、新しい APK を手動でパッケージしてインストールする必要もなく、スマートフォンの再起動も不要です。前提は、デバイスに Root があり、LSPosed（または LSPatch、NPatch などの互換ローダ）が設定されていることです。アプリのプライベートな難読化クラス名が関与する場合は、ユーザー自身の提供か、MCP を通じた逆コンパイルサービス（REA、MT 管理者の APK MCP など）への接続が必要です。詳しくは[動的 Hook](https://github.com/niki914/zafiro/blob/main/docs/android/ja/ai-xposed-dynamic-hooks.md)を参照してください。

## バックグラウンド仮想ディスプレイ Phone-Use と、メーカー製のクローズドな AI フォンのような方式には何の違いがありますか？私のスマートフォン使用を妨げますか？

核心的な違いはオープンさにあります。豆包手机のようなメーカー製のクローズドなソリューションは特定のハードウェアとクローズドなクラウドモデルに縛られますが、Zafiro は MIT オープンソースと BYOK モードを採用し、任意の Android 8.0+ スマートフォンで Shizuku または Sui（Root 不要）を設定すればバックグラウンド仮想ディスプレイでアプリを自動操作でき、モデルも完全に自分で選べます。実行中も物理メインディスプレイは占有されず、引き続きメッセージを返したり動画を見たりできます。画面にはミニフローティングカードがバックグラウンドの進捗を表示し、タップして展開し閲覧したり直接タッチ介入したりできます。Shizuku / Sui がない場合は自動的にメインディスプレイのアクセシビリティ・モードにフォールバックします。詳しくは[Phone-Use とバックグラウンド仮想ディスプレイ](https://github.com/niki914/zafiro/blob/main/docs/android/ja/virtual-display-phone-use.md)を参照してください。

## Zafiro の CodeMode とは何ですか？本当にトークンを節約できますか？

CodeMode は Zafiro でデフォルト有効なツール実行アーキテクチャです。すべての MCP ツール、カスタム Python ツール、一部の低頻度の内蔵ツールを、大規模モデルへ送る `tools` Schema から折りたたんで隠し、リクエストのプレフィックスを安定に保って Prompt Cache のヒット率を上げます。モデルが必要なときは内蔵の BM25 エンジンを通じて必要に応じて API を発見し、デバイス上の QuickJS サンドボックスの中で1つの非同期 JavaScript を使って複数のツールをチェーン呼び出しし、中間結果をローカルで絞り込めます。これにより Schema サイズと多ターン推論の往復コストの両方を減らせます。同時に `/compact` によるコンテキスト圧縮と繰り返し呼び出しの無限ループ保護も提供します。詳しくは[CodeMode とコンテキスト管理](https://github.com/niki914/zafiro/blob/main/docs/android/ja/codemode-token-optimization.md)を参照してください。

## Zafiro の双方向 MCP とは何を意味しますか？Claude Code / Cursor に私の Android スマートフォンを制御させることはできますか？

できます。双方向 MCP には二つの方向が含まれます。一つはスマートフォン側がクライアントとなり、HTTP/HTTPS（カスタムリクエストヘッダ対応）を通じて外部 MCP サービスに接続してツールを拡張し、自動的に CodeMode の折りたたみ管理に組み込む方向です。もう一つは、Zafiro 自身がステートレスな Streamable HTTP MCP Server（`/mcp`）を内蔵し、Bearer Token 認証と `127.0.0.1` における DNS Rebinding 防護に対応し、スマートフォンの画面操作、スクリーンショット、アプリ起動などの内蔵ツール、および有効化済みのカスタム Python ツールを、PC 上の Claude Code、Cursor などの Coding Agent に公開して実機デバッグや自動化テストをさせる方向です。詳しくは[双方向 MCP](https://github.com/niki914/zafiro/blob/main/docs/android/ja/two-way-mcp.md)を参照してください。

## Breeno と XiaoAi を置き換えた後、アラーム設定、天気確認、懐中電灯をつけることが遅くなりますか？

遅くなりません。置換ルール（Takeover Rules）を通じて、天気を確認する、アラームを設定する、懐中電灯をつける、タイマーを設定する、電話をかけるといった標準のシステムコマンドは標準の Breeno または XiaoAi に即座に戻してそのまま実行させ、大規模モデルによる本格的な質問応答、資料調べ、メモリやツールチェーンの呼び出しが必要なときにだけ Zafiro が引き継ぎます。現在 LSPosed を通じて ColorOS の Breeno（`com.heytap.speechassist`）と HyperOS の XiaoAi／超級小愛（`com.miui.voiceassist`）に対応しており、回答と思考ブロックはネイティブカード画面に直接レンダリングされます。詳しくは[システム音声アシスタント置換](https://github.com/niki914/zafiro/blob/main/docs/android/ja/voice-assistant-takeover.md)を参照してください。

## 対応している Android バージョン、UI 言語、大規模モデルサービス事業者はどれですか？

- **システムバージョン**：Android 8.0（API 26）以上。
- **UI 言語**：8 種の言語を内蔵——簡体字中国語、繁体字中国語、English、日本語、Español、Русский、العربية（アラビア語、RTL 対応）、فارسی（ペルシア語、RTL 対応）。
- **モデルサービス事業者（BYOK）**：OpenAI、Anthropic、Google Gemini、DeepSeek、OpenRouter、および任意の互換エンドポイントの設定に対応し、カスタムリクエストヘッダ、複数モデルの切り替えと思考深度のコントロールに対応します。

## 私のチャット記録と API キーは安全ですか？機種変更時のバックアップはどうすればよいですか？

会話、メモリ、設定、動的 Hook はデフォルトでスマートフォン上に保存され、クラウドアカウントへの紐付けは強制しません。サードパーティのモデル API に送る前に、ローカルマスキングパイプラインがルールに基づいて `sk-...` などの API キーやカスタム設定した機密パターンを自動的に取り除きます。Shell コマンドは内蔵の高リスクコマンドの遮断と 4 つのモードを持つ承認ポリシーに従います（詳しくは[セキュリティとプライバシー](https://github.com/niki914/zafiro/blob/main/docs/android/ja/security-and-privacy.md)を参照）。機種変更時は単一の `.zafiro` ファイルをエクスポートでき、必要に応じて 8 グループをチェックして移行でき、モデル API キー、カスタムリクエストヘッダ、MCP 認証情報はデフォルトで全て剥離されます（詳しくは[ローカルバックアップと機種変更時の移行](https://github.com/niki914/zafiro/blob/main/docs/android/ja/backup-and-restore.md)を参照）。

## Zafiro は無料でオープンソースですか？どう入手できますか？

Zafiro は **MIT ライセンス**で完全オープンソース、無料であり、アプリ自体にサブスクリプション料金はありません。あなたが自分で設定したモデル API の使用量（BYOK）については、対応サービス事業者に支払いが必要です。[GitHub Releases](https://github.com/niki914/zafiro/releases/latest) から APK を直接ダウンロードしてインストールでき、あるいは [README_CN.md](https://github.com/niki914/zafiro/blob/main/README_CN.md) の説明に従ってソースコードから自身でビルドすることもできます。
