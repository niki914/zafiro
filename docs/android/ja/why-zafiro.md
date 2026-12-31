# なぜ Zafiro なのか：Android 向けオープンソース BYOK AI エージェントの全体像と権限の境界

> Zafiro は Android 8.0+（API 26）で動作するオープンソースの BYOK（Bring Your Own Key／API キーは自分で用意する）AI エージェントで、MIT ライセンスで提供されています。単なるチャット UI のラッパーではなく、ローカル優先のデバイス上実行ランタイムです。バックグラウンドの仮想ディスプレイ経由で他のアプリを自動操作でき（特定ハードウェアとクローズドなクラウドモデルに紐付いたメーカー製 AI フォンのような「バックグラウンドで AI が代行操作する」体験を提供しつつ、それらには縛られません）、スマートフォン上で Python 3 / Shell / SSH を実行でき、CodeMode で複数ツールを呼び出す際のトークン消費を抑え、MCP に双方向対応し、Root + LSPosed / LSPatch / NPatch 環境では Xposed モジュールをその場で書いてデバッグしたり、システムの音声アシスタントを置き換えたりできます。

## 普通の AI チャットアプリやメーカー製アシスタントと何が違うのか

Android で AI エージェントを探すと、よく見かける方式は大きく三つに分かれます。会話しかできないチャットクライアント、特定のハードウェアや閉じたクラウドサービスに紐付いたメーカー製スマートフォンアシスタント（豆包手机／豆包手机助手のような製品や、各メーカーの ROM 内蔵アシスタント）、そして手書きの固定スクリプトに頼る従来型のアクセシビリティツールです。Zafiro は四つ目の分類——**自分のスマートフォン上で動作し、モデルに依存せず、コードが完全にオープンソースのローカルランタイム**——という位置付けです。

| 観点 | 普通の AI チャットアプリ | 豆包手机／メーカー製の閉じたスマートフォンアシスタント | 従来型のアクセシビリティスクリプト | Zafiro |
|---|---|---|---|---|
| モデル選択 | 会話専用、または単一サービスに固定 | メーカー自社のクラウドモデルに固定 | 大規模モデルによる判断なし | **BYOK**：OpenAI、Anthropic、Gemini、DeepSeek、OpenRouter、その他任意の互換エンドポイント（カスタムリクエストヘッダにも対応） |
| ハードウェアと OS の前提条件 | 任意の Android | 特定機種や特定 OS バージョンに紐付くことが多い | 任意の Android | 任意の **Android 8.0+（API 26）** デバイスにインストールして利用可能 |
| 他のアプリの操作 | 対応していない | メーカーのホワイトリストやクラウド側のポリシーに制限される | 座標と固定ルールを手書きする必要がある | **セマンティックツリー＋スクリーンショットによる二層 Phone-Use**、Shizuku / Sui によるバックグラウンド仮想ディスプレイでフォアグラウンドを奪わない |
| ローカルコードとツールの拡張 | なし | 閉じており、ユーザーの拡張はほぼ認められない | 限定的なスクリプト | **Python 3（Chaquopy）**、Shell、SSH、QuickJS **CodeMode**、Skills、**双方向 MCP** を内蔵 |
| システムレベルでのカスタマイズ能力 | なし | メーカーのシステム内に閉じている | なし | Root + **LSPosed / LSPatch / NPatch** が任意選択可能：デバイス上で動的 Hook（Xposed）を書き／コンパイル／デバッグする、Breeno／XiaoAi を置き換える |
| データとプライバシーの境界 | サードパーティ経由で中継されることが多い | 実行もデータもクラウド依存が多い | ローカルで動作 | **ローカル Room データベース**＋モデルへ送る前のローカル機密情報マスキング＋Shell コマンドの承認＋`.zafiro` によるローカルバックアップ |
| オープンソースライセンス | クローズドが多い | クローズド | クローズド、または制限付き | **MIT オープンソース**、ソースコードが透明で、自身でビルドも可能 |

## 権限の階段：Root なしでどこまで使え、Root で何が増えるのか

Zafiro は Root を強制しません。権限は機能ごとに段階的に解放されるので、実際に使う層だけを有効にすれば十分です。

| 権限レベル | 解放される機能 | 説明 |
|---|---|---|
| **特殊な権限なし** | 複数モデルの BYOK 対話、CodeMode、ローカル Python 3 と Py-Meta-Tool、Skills、ローカルメモリ、機密データのマスキング、テキスト選択のショートカット操作、アプリ内 Web/HTML プレビュー、LaTeX レンダリング、双方向 MCP、SSH、`.zafiro` によるローカルバックアップ | インストールしてすぐに使えます。日常の質問、スクリプト執筆、リモート開発機への接続、外部 MCP の接続はいずれも Root も Shizuku も不要です |
| **アクセシビリティサービス** | メインディスプレイでの Phone-Use、Browser-Use | エージェントが現在の画面を直接操作します。Shizuku を設定していないデバイス向けです |
| **Shizuku または Sui（Root 不要）** | **バックグラウンド仮想ディスプレイでの Phone-Use**、Shizuku 権限での Shell | 独立した仮想ディスプレイ上でアプリを実行するので、メインディスプレイではそのまま動画を見たりメッセージを返したりでき、互いに干渉しません |
| **Root + LSPosed / LSPatch / NPatch** | **動的 Hook（スマートフォン上で Xposed モジュールを書く）**、**システム音声アシスタントの置換（Breeno／XiaoAi）**、Root 権限での Shell | カスタマイズやリバースエンジニアリング／デバッグを行うユーザー向けです。有効にしなくても他の機能には一切影響しません |

## クライアント設計：ネイティブ UI と多言語対応

Zafiro は、WebView にコマンドラインを載せたようなギーク向けの実験ツールではありません。メイン画面は Jetpack Compose のネイティブ実装です。

- **切り替え可能なデザイン言語**：**Material 3 Expressive**、**Material 3**、そして `kyant0:backdrop` に基づく **Apple Liquid Glass** スタイルを内蔵。UI の一部分だけにテーマスタイルを個別に上書きでき、低スペックデバイスではぼかし効果を自動的に弱めてグラフィックスメモリの使用量を抑えます。
- **8 種の UI 言語と完全な RTL**：簡体字中国語、繁体字中国語、English、日本語、Español、Русский、العربية、فارسی に対応。アラビア語とペルシア語ではレイアウト全体のミラーリングが完了しており、同時にコードブロックとログ領域の表記は左から右（LTR）を保ちます。

## Zafiro が向いている人／向いていない人

- **向いている人**：
  - 自分のモデル API キー（または中継エンドポイント）を持っており、大規模モデルを Android の画面、ファイルシステム、Python、Shell、SSH、MCP ツールチェーンに本当に接続したい人；
  - 豆包手机のような「AI がバックグラウンドでアプリを操作してくれる」体験が欲しいが、オープンソースであること、機種に縛られないこと、モデルを自由に変えられることを重視する人；
  - Root / LSPosed / LSPatch / NPatch をいじっており、エージェント自身が Xposed Hook を書き、DEX にコンパイルし、仮想ディスプレイの中で自己テストする閉ループを体験したい、あるいは Breeno／XiaoAi を自分で選んだ大規模モデルに置き換えたい人；
  - PC で Claude Code / Cursor を使っており、実機 1 台を MCP 経由で、操作可能・スクリーンショット撮影可能・カスタムツール実行可能な周辺機器として公開したい人。
- **向いていないかもしれない人**：
  - API キーを設定したくなく、無料で設定不要、月額サブスクリプション型のクラウドチャットアプリが欲しいだけの人；
  - デバイスの OS が Android 8.0（API 26）未満の人。

---

### 続きを読む

- [動的 Hook：スマートフォン上で Xposed / LSPosed モジュールを直接書いてコンパイルし、デバッグする](https://github.com/niki914/zafiro/blob/main/docs/android/ja/ai-xposed-dynamic-hooks.md)
- [CodeMode とコンテキスト管理：QuickJS サンドボックスと漸進的発見でトークン消費を下げる](https://github.com/niki914/zafiro/blob/main/docs/android/ja/codemode-token-optimization.md)
- [Phone-Use とバックグラウンド仮想ディスプレイ：オープンソースのバックグラウンド自動操作ソリューション](https://github.com/niki914/zafiro/blob/main/docs/android/ja/virtual-display-phone-use.md)
- [双方向 MCP：スマートフォンを外部 MCP サービスに接続し、実機を Coding Agent に公開する](https://github.com/niki914/zafiro/blob/main/docs/android/ja/two-way-mcp.md)
- [システム音声アシスタントの置換：Breeno と XiaoAi を自分で選んだ大規模モデルに置き換える](https://github.com/niki914/zafiro/blob/main/docs/android/ja/voice-assistant-takeover.md)
- [デバイス上の Python、Shell、SSH と Skills 拡張](https://github.com/niki914/zafiro/blob/main/docs/android/ja/python-shell-ssh-skills.md)
- [日常の操作とメモリ：テキスト選択のショートカット、クイックプロンプト、会話の分岐](https://github.com/niki914/zafiro/blob/main/docs/android/ja/daily-workflow.md)
- [セキュリティとプライバシー：モデルへ送る前のローカルマスキングと Shell コマンド承認](https://github.com/niki914/zafiro/blob/main/docs/android/ja/security-and-privacy.md)
- [ローカルバックアップと機種変更時の移行：単一の `.zafiro` ファイル](https://github.com/niki914/zafiro/blob/main/docs/android/ja/backup-and-restore.md)
- [よくある質問（FAQ）](https://github.com/niki914/zafiro/blob/main/docs/android/ja/faq.md)
