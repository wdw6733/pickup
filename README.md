# 取件

一个只做一件事的 Android 小应用：用你自己的淘宝账号登录后，出示**菜鸟驿站身份码**（扫码取件），并列出**待取包裹**。

## 功能

- 首页大卡片显示官方身份码（条形码，若官方页面同时提供二维码也一并显示）；轻触全屏放大，可旋转横置，便于驿站扫码。
- 身份码在屏幕上可见时自动把窗口亮度调到最高并保持常亮，离开后恢复。
- 顶栏状态胶囊：「N 个待取」（强调色）或「暂无待取」，轻触滚动到包裹列表。
- 待取包裹列表：驿站、取件码、快递公司、到站时间（以官方页面实际显示为准）；每个包裹卡片有「出示身份码」按钮，直接全屏出示。
- 「近日签收」折叠区（官方页面提供时显示）。
- 包裹读取 12 秒硬超时：官方显示 0 件待取时显示「暂无待取包裹」，读不到时显示「读取失败 · 重试 / 查看官方列表」，不会一直停在骨架屏。
- 菜单「导出诊断信息」：收集隐藏页面的加载地址、标题、最近捕获的 mtop 接口名与截断 JSON、包裹页文字，手机号只保留后 4 位、去掉 Cookie/Token 等字段，通过系统分享发送。
- 下拉刷新、身份码单独刷新；加载骨架屏、空状态、未登录状态、错误重试。
- 登录：在应用内全屏打开**淘宝官方 H5 登录页**，用手机号 + 短信验证码登录，登录完成后自动回到首页。
- 退出登录：清除应用内淘宝/菜鸟网页的 Cookie 与网页存储。
- 桌面长按图标有静态快捷方式「出示身份码」，直接打开全屏身份码。
- **扫码取件**：首页「扫码取件」大按钮（桌面长按图标也有「扫码取件」快捷方式），用相机扫驿站贴的二维码（竖屏、可开手电筒，也可从相册选二维码图片）：
  - 网址（http/https，任意域名，含 `m.tb.cn` 短链）：在应用内全屏网页中打开，与应用共用淘宝登录状态；跳到淘宝登录页时可直接在里面登录后继续。
  - `taobao://`、`tbopen://`、`tmall://`、`cainiao://` 等应用链接：从 `url`、`h5Url`、`targetUrl`、`redirect` 等参数中解出（可多层、URL 编码）网页地址后打开。
  - 其他内容：弹窗显示原文，可「复制」「分享」，请把内容发给开发者。
  - 最近一次扫码内容（只在内存中）会写进「导出诊断信息」，只保留协议、域名、路径和参数名，Token / 签名类参数值打码。
- 跟随系统浅色/深色模式。

## 工作方式与隐私

- 数据来源优先级：① 官方 H5 页面自己发出的 mtop 请求返回的 JSON（在页面脚本运行前通过 `WebViewCompat.addDocumentStartJavaScript` 注入 `pickup-hook.js`，包装 XMLHttpRequest / fetch / JSONP 回调，只在页面内存中保留最近 40 条响应）；② 页面文字（待取件页签计数、包裹卡片、官方空状态）作为后备。捕获的数据不会发往任何地方。

- 身份码和包裹信息全部来自官方页面（`pages-fast.m.taobao.com` 的 identity-code / m-end-school-tab 页面，失败时回退到 `page.cainiao.com` 的身份码页面）。官方页面在应用界面下方的 WebView 中运行，应用读取页面上已显示的条码图片和文字，重新排版为卡片。
- 不生成、不伪造任何码值；读不到就显示加载失败或「查看官方列表」。
- 应用本身不保存账号、Cookie、身份码或包裹信息；登录状态只存在于系统 WebView 的 Cookie 中。
- 申请 `INTERNET` 与 `CAMERA`（仅扫码时运行时申请，拒绝后仍可从相册识别）权限，`allowBackup=false`，仅允许 taobao / tmall / alipay / cainiao / alibaba 的 HTTPS 页面在应用内导航；扫码打开的页面例外，可访问任意 HTTPS 域名（http 自动升级为 https，不加载明文页面，拦截跳转其他应用）。

## 构建

GitHub Actions（`.github/workflows/build.yml`）：JDK 17、Gradle 8.7、AGP 8.5.2、Kotlin 1.9.24、compileSdk/targetSdk 34、minSdk 26。每次推送到 `main` 会构建 debug APK，产物名 `pickup-debug-apk`。

## 更新日志

### 1.2.0
- 新增：「扫码取件」——首页按钮 + 桌面快捷方式；相机扫码（竖屏、手电筒）与相册识别（ZXing）；运行时申请相机权限。
- 新增：扫到网址时在应用内全屏网页打开（共用登录 Cookie、标题 + 进度条 + 关闭按钮，可在其中完成淘宝登录）；应用链接自动解出内嵌网页地址；其他内容弹窗显示并可复制 / 分享。
- 新增：诊断信息包含最近一次扫码内容（脱敏）及扫码页面的导航记录。

### 1.1.0
- 修复：待取包裹一直显示骨架屏。包裹页要求验证时不再把整个应用标为「未登录」导致状态卡死；页面无响应时轮询不再被永久阻塞；增加 12 秒硬超时与一次自动重载。
- 新增：document-start 注入的 mtop 响应捕获（XHR / fetch / JSONP），优先从 JSON 解析待取与已签收包裹，页面文字作为后备；识别官方「待取件 0」计数与空状态。
- 新增：顶栏「N 个待取 / 暂无待取」胶囊、包裹卡片「出示身份码」按钮、「近日签收」折叠区。
- 新增：菜单「导出诊断信息」（已脱敏，系统分享）。
- 隐藏 WebView 记录导航事件（不含查询参数值），便于诊断。

### 1.0.0
- 首个版本：菜鸟身份码 + 待取包裹。

## 致谢与许可

页面识别逻辑（登录检测、身份码图片定位、官方刷新按钮恢复、包裹列表定位、登录页外框隐藏）改编自
[HandyCode](https://github.com/xianhe51920/handycode) 项目的 `official-identity.js`、`cainiao-layout.js`、`taobao.html`、`taobao-login-chrome.js`，
其以 MIT 许可证发布（Copyright (c) 2026 HandyCode contributors），完整许可证见 `third_party/HandyCode-LICENSE.txt`。
改编文件：`app/src/main/assets/pickup-extract.js`、`app/src/main/assets/login-chrome.js`。`pickup-hook.js` 为本项目原创。

扫码使用 [ZXing](https://github.com/zxing/zxing)（Apache-2.0）与 [zxing-android-embedded](https://github.com/journeyapps/zxing-android-embedded)（Apache-2.0）。
