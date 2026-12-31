# 動的 Hook：AI エージェントがスマートフォン上で直接書いてコンパイルし、デバッグする Xposed / LSPosed モジュール

> Zafiro の動的 Hook（Dynamic Hooks）なら、AI エージェントが Android スマートフォン上で複数ファイルの Java 8 Hook コードを書き、デバイス上の ECJ コンパイラで DEX にコンパイルし、対象アプリに組み込んで、仮想ディスプレイの中で自らコールドスタートしてテストし、検証できます。LSPosed、LSPatch、NPatch などのモジュールローダと互換性があり、PC も、手動での APK のパッケージングとインストールも、スマートフォンの再起動も一切不要です。

## 実際に使ってみると

従来、Xposed / LSPosed モジュールを一つ書く流れは重いものでした。PC で Android Studio を開き、Gradle を設定し、対象クラスを調べて、Hook を書き、APK にコンパイルし、スマートフォンに転送してインストールし、LSPosed でスコープにチェックを入れて、対象アプリを強制停止し、手動で開いて再現し、logcat をめくってエラーを切り分けて、また PC に戻ってコードを直して繰り返す、という具合です。

Zafiro では、その全工程が 1 回の会話の中の閉ループに収まります。

1. Zafiro に要件を伝えます。たとえば「このアプリの起動時広告をブロックして」「このポップアップを遮断して」「このメソッドを Hook して呼び出し時のパラメータを記録して」などです；
2. エージェントがパッチスイートを作成し、Java ソースコードを書いて、スマートフォン上で直接 DEX にコンパイルします（構文エラーやシグネチャのエラーがある場合、コンパイラの診断結果がエージェントに直接返され、エージェント自身が通るまで直します）；
3. コンパイル成果物を書き込んだ後、エージェントが対象アプリを強制停止し、**バックグラウンド仮想ディスプレイ**の中で対象アプリを起動して、画面を自分で操作しながらトリガー経路をたどり、同時に構造化ランタイムイベントログを読んで Hook がすでに命中したことを確認します；
4. あなたは横で仮想ディスプレイのフローティングウィンドウを見ていれば十分です。**PC に触れる必要も、新しい APK を手動でインストールする必要も、スマートフォンを再起動する必要も、繰り返し自分で開いてテストする必要もありません**。エージェントが `BOOT` と `HOOK_OK` の全項目通過とランタイム例外ゼロを確認した時点で、パッチが正式に有効になります。

## 具体的に何に使えるのか

- **起動時広告と邪魔なポップアップの除去**：既知の広告 SDK の初期化を遮断する、起動画面のカウントダウンをスキップする、特定のプロモーション用 Dialog やアップグレード用ポップアップを遮断する。
- **アプリの挙動のカスタマイズ**：スイッチ用メソッドの戻り値を変える、不要な画面入口を削る、日常で頻繁に使うアプリの操作感を細かく調整する。
- **リバースエンジニアリングとランタイムデバッグ**：対象メソッドやコンストラクタを Hook し、コールバックの中で引数や戻り値を出力したり、`api.getPath(...)` で深い階層のオブジェクトフィールドを読んだりし、`api.emit(...)` で構造化 JSON イベントを出力して問題を特定する。
- **軽量で一元管理**：小さな修正のたびに独立した Xposed APK を入れる必要がなく、すべてのパッチスイートが Zafiro の Hook 管理画面に集約され、いつでも有効化・無効化・編集・削除できます。

## 「PC 不要、パッケージング不要、自己検証」の仕組み

処理全体がスマートフォン上で完結し、5 つの段階から構成されます。

1. **管理された動的 Hook の Java 契約（Java 8、`minSdk 26`）**
   エージェントは `de.robv.android.xposed.*` を直接取り込むのではなく、Zafiro が提供する `com.niki914.xposed.api.dynamic.*` に向けて複数ファイルの Java 8 ソースコードを書きます（引数なしの public コンストラクタを持つ `DynamicHook` を実装します）。インターフェースはメソッドとコンストラクタの Hook（`hookBefore`、`hookAfter`、`hookMethod`、`hookAllMethods`、`hookConstructor`、`hookAllConstructors`、`hookMember`）、リフレクション呼び出しとフィールドの読み書き（`callMethod`、`getField`、`setField`、`getPath`）、ClassLoader の明示的な束縛（`withClassLoader`）、およびログとイベント出力（`log`、`emit`、`dump`）をカバーします。
2. **デバイス上の DEX コンパイラ（`libs/dex-compiler`）**
   ソースコードはスマートフォン上で ECJ によってコンパイルされ、DEX にパッケージングされます。クラウドのコンパイルサーバーには依存しません。コンパイル時のインポートは、よく使う Java / Android フレームワークパッケージと `com.niki914.xposed.api.dynamic.*` のホワイトリスト内に制限されます。
3. **動的組み込みと遅延ロードのリトライ**
   コンパイル済みの DEX スイートはパッケージ名ごとに端末内に書き込まれ、対象アプリのコールドスタート時、`Application.attachBaseContext` の後に同期的に `onLoad(DynamicHookApi)` を呼び出して登録が完了します。対象クラスが後から動的にロードされる DEX の中にある場合、クラス名文字列ベースの Hook は新しい `BaseDexClassLoader` が現れた時点で自動的にリトライされます（先に `deferred=true` を伴う `HOOK_ERR` を出し、命中後に `deferred-hooked` の `HOOK_OK` を補完します）。
4. **仮想ディスプレイでの自己テストと構造化イベントの検証**
   エージェントは Shizuku または Root を使って `am force-stop <packageName>` で対象アプリをコールドスタートし、仮想ディスプレイ上で起動して対応する画面をトリガーした後、`dynamic_hooks/events/<packageName>.jsonl` を読み、最新の `pid` に基づいて `BOOT`、期待されるすべての `HOOK_OK`、`RUNTIME_ERR` ゼロ、そしてトリガー後の `LOG` / `EMIT` レコードを照合します。クラスパスやパラメータシグネチャの書き間違いがある場合、`HOOK_ERR` には候補メソッドシグネチャや ClassLoader のチェーンが含まれて返されるので、エージェントは手探りで推測するのではなく、実際のランタイム情報に基づいて修正できます。
5. **例外サーキットブレーカーとバックアップ移行**
   ホストランタイムにはコールバック用サーキットブレーカーが内蔵されており（異常が多発すると自動的に `tripped` してホストを保護します）。パッチスイートは [`.zafiro` バックアップ](https://github.com/niki914/zafiro/blob/main/docs/android/ja/backup-and-restore.md) の **Hooks** グループと一緒に完全にエクスポートして移行することもできます。

## 最小のソースコード例

```java
package com.example.patch;

import com.niki914.xposed.api.dynamic.DynamicHook;
import com.niki914.xposed.api.dynamic.DynamicHookApi;

public class MainHook implements DynamicHook {
    @Override
    public void onLoad(DynamicHookApi api) {
        api.hookBefore(
            "com.example.app.FeatureGate",
            "isEnabled",
            new Object[] { "java.lang.String", "int" },
            ctx -> {
                String key = (String) ctx.args()[0];
                if ("splash_ad".equals(key)) {
                    ctx.setResult(Boolean.FALSE);
                    api.emit("ad_blocked", "{\"key\":\"" + key + "\"}");
                }
            }
        );
    }
}
```

## 前提条件と境界の説明

| 項目 | 実際の状況 |
|---|---|
| **モジュールローダと権限** | スイートを組み込むには **Root** が必要で、対象アプリは **LSPosed**（または **LSPatch**、**NPatch** などの互換ローダ）のスコープ内にある必要があります。対象アプリのコールドスタートには Shizuku または Root が必要です |
| **逆コンパイルツールの内蔵有無** | **内蔵していません**。関与するのが Android の標準フレームワーク API（Toast、Dialog、Activity ライフサイクルなど）だけであれば、エージェントは直接書けます。対象アプリの難読化されたクラス名や業務メソッドが関与する場合、エージェントが**クラス名を勘で推測することはなく**、あなたが直接提供するか、[MCP](https://github.com/niki914/zafiro/blob/main/docs/android/ja/two-way-mcp.md) を通じて逆コンパイルサービス（例：[REA](https://github.com/morluto/rea) や MT 管理者に内蔵の「APK MCP」）に接続する必要があります |
| **スマートフォンの再起動が必要か** | **スマートフォンの再起動は不要です**。ただし、新しくコンパイルした DEX が読み込まれるには対象アプリの**コールドスタート**（強制停止して開き直す）が必要です |
| **システムプロセスの保護** | `uid < 10000` のシステムプロセスには動的 Hook が**決してロードされません**。システムフレームワークを誤って触って異常や再起動ループを引き起こすのを防ぐためです |
| **初回作成時の確認** | App Patch スイートを初めて作成する前には、ユーザーに一度きりの明確な同意を求めます |
| **アカウントやプライバシー画面に触れる検証** | 個人のログイン状態や複雑な手動操作が必要なトリガー経路については、エージェントがあなたに画面上で自分で操作してもらった後、戻ってきてランタイムイベントを読んで結果を照合します |

---

### 関連ドキュメント

- [Phone-Use とバックグラウンド仮想ディスプレイ](https://github.com/niki914/zafiro/blob/main/docs/android/ja/virtual-display-phone-use.md) — エージェントが仮想ディスプレイの中で対象アプリを自動で開いてテストする方法
- [双方向 MCP](https://github.com/niki914/zafiro/blob/main/docs/android/ja/two-way-mcp.md) — REA や MT 管理者の APK MCP に接続し、「逆コンパイル分析 → Hook を書く → 仮想ディスプレイで検証」というチェーンを通す
- [ローカルバックアップと機種変更時の移行](https://github.com/niki914/zafiro/blob/main/docs/android/ja/backup-and-restore.md) — Hooks スイートを `.zafiro` バックアップと一緒に移行する方法
- [なぜ Zafiro なのか](https://github.com/niki914/zafiro/blob/main/docs/android/ja/why-zafiro.md) — 権限の階段と能力の全体像を確認する
