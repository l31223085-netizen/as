# Keizai Mod (Minecraft 1.20.1 / Forge 47)

## ビルド方法
設定済みです。このフォルダの中身をすべてGitHubにアップロードすると、Actionsでビルドされます。
Actionsの結果から `keizai-jar` をダウンロードし、中の `keizai-1.0.0.jar` を `mods` フォルダに入れてください。
PCでビルドする場合はJDK 17を入れて `gradlew build renameJar` を実行します(`-unobfuscated` が付かない方を使います)。

## コマンド
通貨コード「G」は基軸通貨です。初参加時に10000Gもらえます。

| コマンド | 内容 |
|---|---|
| /money | 所持金 |
| /pay 相手 通貨 金額 | 送金 |
| /fx 元通貨 先通貨 金額 | 両替(手数料1%) |
| /currency create コード float または fixed 準備金 レート 名前 | 通貨発行 |
| /currency list | 一覧 |
| /currency regime コード float または fixed | 相場制度の変更 |
| /currency print コード 金額 | 増発 |
| /currency interest コード 0～20 | 政策金利 |
| /company create ID 通貨 資本金 会社名 | 会社設立 |
| /company issue ID 株数 | 新株発行(上場) |
| /company dividend ID 金額 | 配当 |
| /stock list, buy ID 株数, sell ID 株数 | 株の売買 |
| /market sell 通貨 価格 | 手に持った物を出品 |
| /market sellco 会社ID 価格 | 会社の商品として出品 |
| /market list, buy 番号, cancel 番号 | 市場 |
| /bank deposit 個数, withdraw 個数 | エメラルドとGの交換 |

## 共同運営
`currency コード` と `company ID` で同じ操作が使えます。

| コマンド | 内容 |
|---|---|
| /currency invite コード 相手 | 招待(代表者のみ) |
| /currency join コード | 招待を承認 |
| /currency kick コード 相手 | 解任(代表者のみ) |
| /currency leave コード | 脱退 |
| /currency members コード | メンバー一覧 |
| /currency support コード 金額 | Gを準備金に追加(返ってきません) |

共同運営者は増発・金利・制度変更(通貨)、新株発行・配当・会社名義の出品(会社)ができます。増発分は代表者に入ります。死亡時の下落は、代表者なら通貨5%・株8%、共同運営者ならその半分です。

例: `/currency create YEN float 5000 1 えん` → `/company create shop YEN 1000 たかし商店` → `/company issue shop 500`

## 仕組み
- 5分ごと(サーバー稼働中)に相場が動く。平均するとゆっくり上昇、上下の揺れあり
- 変動制: 買われると上がり、売られると下がる
- 固定制: レート固定。準備率が30%を切ると崩壊して暴落し、変動制になる
- 増発はインフレ(通貨安・準備率低下)。高金利は通貨高だが利息で通貨量が増える
- 発行者が死ぬと通貨-5%(固定制は準備金-5%)、社長が死ぬと株-8%(各5分に1回まで)
- 通貨の売却は準備金の範囲、株の売却は会社の現金の範囲でのみ可能
- データはワールドフォルダの `keizai.json` に保存

数値は `Economy.java` の上部と `KeizaiMod.java` の PERIOD_TICKS で調整できます。
