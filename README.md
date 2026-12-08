# 火花管家

在 Android 手机上一键给抖音好友（和群聊）各发一条私信，续上火花。独立 App，不需要电脑，支持多个抖音账号。

**下载**：到 [Releases](../../releases/latest) 下载 `spark-keeper-x.y.z.apk`，Android 8.0 及以上。装好后 App 会自己检查新版本，可以在 App 里直接更新。

> 这是个人项目，用的是抖音网页版未公开的接口，不是抖音官方工具。抖音改版后可能失效。请只给自己的好友发消息，发送频率保持在正常聊天的水平。

## 截图

截图在演示模式下拍摄，好友和消息都是虚构的（登录页是未登录的测试账号）。

| 一键续火花 | 好友 | 文案模板 |
|---|---|---|
| <img src="docs/screenshots/home.png" width="240" alt="首页：正在续火花，显示进度和结果"> | <img src="docs/screenshots/friends.png" width="240" alt="好友列表：火花天数、今天是否已发、勾选"> | <img src="docs/screenshots/template.png" width="240" alt="文案编辑：变量按钮和实时预览"> |

| 发送记录 | 手机号登录 | 应用内更新 |
|---|---|---|
| <img src="docs/screenshots/history.png" width="240" alt="发送记录：每个好友发了什么、结果"> | <img src="docs/screenshots/login.png" width="240" alt="App 里的手机号验证码登录界面"> | <img src="docs/screenshots/update.png" width="240" alt="更新提示：版本、说明、下载并安装"> |

## 功能

- **一键续火花**：给勾选的好友依次发一条私信，首页实时显示进度和结果。
- **App 内登录**：输入手机号、收验证码就能登录，界面是 App 自己的，背后操作抖音网页版的登录表单。出现滑块等安全验证、或者表单认不出时，自动切回网页，由你自己完成。
- **多账号**：每个账号的登录数据互相隔离（需要系统 WebView 支持多配置文件，较新的版本都支持）。两个备注登录了同一个抖音号时，同一个好友一天也只发一次。
- **查看私信**：在 App 里打开抖音网页版私信，排成手机 App 的样子：先是会话列表，点进去看聊天，返回键回列表。
- **群聊火花**：群聊和单聊一样可以勾选、发送。
- **文案模板**：
  - 文案库随机挑一条，尽量不和最近发给同一个人的重复。也可以给某个好友设置专属文案。
  - 支持变量，见下方「文案变量」。
- **自动重试**：断网、连接超时，或抖音返回 5xx / 429 时，自动重试 3 次（间隔 5 / 15 / 30 秒）。每次重试前先等网络恢复。
- **单个重试**：在「记录」里可以逐个重试失败的好友，也可以一次重试本次所有失败的（结果未确认的不在其中，要单独确认后再发）。
- **防重复**：发送前先记一笔「结果未确认」，发送途中 App 被杀也不会再自动发；跨过零点、发送间隔里取消勾选或暂停账号、移除好友后又同步回来，都不会让同一个人一天收到两条。
- **每日提醒**：到点还有火花没续，就发一条通知，点通知直接开始发。
- **应用内更新**：从 GitHub Releases 下载新版本，覆盖安装，登录状态和数据都保留。
- **演示模式**：用内置的模拟页面体验完整流程，不访问抖音，也不会真的发消息。

### 文案变量

| 变量 | 内容 |
|---|---|
| `{name}` | 好友昵称 |
| `{days}` | 今天续上后的火花天数（同步到的天数 +1） |
| `{greeting}` | 按发送时间问候：早上好 / 上午好 / 中午好 / 下午好 / 晚上好 / 晚安 |
| `{hitokoto}` | [一言](https://hitokoto.cn)：发送时联网取一句，取不到时用内置句子 |
| `{date}` `{weekday}` `{time}` | 日期、星期、时间 |
| `{now:格式}` | 自定义时间格式，例如 `{now:M月d日 HH:mm}`，规则同 Java `DateTimeFormatter`，固定北京时间 |

## 用法

1. **首页 → 添加账号**，填一个备注名，然后用手机号和验证码登录。
   想用密码登录，点「改用网页登录」。网页登录页也整理成了手机版式（手机扫不了自己屏幕上的二维码，扫码登录已隐藏）。
2. 登录后自动同步私信会话。有火花的好友默认勾选，其余的在「好友」页自己勾。
3. 回到首页点 **一键续火花**。发送时让 App 留在前台；切走会暂停，切回来后继续。
4. 可以在「设置」里打开每日提醒。

不识别也不绕过任何验证码。遇到安全验证就停下（登录时会切到网页），账号会标成「需要验证」，你在 App 里打开网页手动完成即可。

## 工作原理

- 登录和同步好友在 App 内嵌的 WebView 里进行。App 的登录界面只是换了个外观：手机号和验证码用真实的输入法填进网页的登录表单，再真实地点一下按钮。WebView 以电脑版 Chrome 的身份打开 `www.douyin.com/chat`，因为会话列表和火花天数没有公开接口，只能从页面上读。
- 发送不操作页面。App 在一个不显示的网页里，用浏览器自己的 `fetch` 调用网页版私信使用的 `imapi.douyin.com` 接口：先建会话，再发文字。请求体是 protobuf，鉴权靠这个账号的登录 cookie。群聊直接用同步时读到的会话信息发送。
- 每条结果分三种：
  - **已发送**：抖音确认收到。
  - **失败**：确认没发出去，原因会写在记录里。
  - **未确认**：请求可能已经到了抖音，或者回执里没有消息 ID。这种情况不自动重发，避免重复。
- 登录数据只保存在手机上（各账号的 WebView 配置文件里），App 不会把它上传到任何地方。只有检查更新时会访问 GitHub，只有文案用到 `{hitokoto}` 时会访问 `v1.hitokoto.cn`。

协议参考了 [douyin-im-send](https://github.com/FlechazoPh/douyin-im-send) 和 [relationship-stabilizer](https://github.com/xxcodev/relationship-stabilizer)。

## 构建

需要 JDK 17+ 和 Android SDK（compileSdk 36）。

```bash
./gradlew :app:testDebugUnitTest      # JVM 单元测试
./gradlew :app:assembleDebug          # 调试版
bash scripts/build-apk.sh             # 发布版 → dist/
```

- 发布版签名读取仓库根目录的 `keystore.properties`。这个文件不在仓库里；没有它时会改用调试签名，可以编译安装，但不能覆盖安装 Releases 里的版本。
- 设备测试请用 `adb shell am instrument -w app.sparkkeeper.test/androidx.test.runner.AndroidJUnitRunner`。`connectedAndroidTest` 结束时会卸载 App，登录数据会被清掉。
- 调试版在真机上测重试：执行 `adb shell run-as app.sparkkeeper sh -c 'echo N > files/debug_fail_sends'`，接下来 N 次私信接口请求会像断网一样失败。发布版里没有这段代码。

## 目录

```
app/src/main/assets/automation.js   注入网页的脚本：读会话列表、判断登录状态、整理登录框
app/src/main/assets/demo/chat.html  演示模式 / 测试用的模拟私信页
app/src/main/kotlin/app/sparkkeeper/
  web/      WebView 会话、私信接口（ImApi）、隐藏网页通道（WebTransport）、多账号隔离
  engine/   一键续火花（Engine）、重试、每日提醒、应用内更新（Updater）
  core/     文案模板、一言、时间
  data/     本地数据库和设置
  ui/       界面（Compose）
scripts/    打包脚本、图标生成
```
