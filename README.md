# 取件

一个只做一件事的 Android 小应用：用你自己的淘宝账号登录后，出示**菜鸟驿站身份码**（扫码取件），并列出**待取包裹**。

## 功能

- 首页大卡片显示官方身份码（条形码，若官方页面同时提供二维码也一并显示）；轻触全屏放大，可旋转横置，便于驿站扫码。
- 身份码在屏幕上可见时自动把窗口亮度调到最高并保持常亮，离开后恢复。
- 待取包裹列表：驿站、取件码、快递公司、到站时间（以官方页面实际显示为准）。
- 下拉刷新、身份码单独刷新；加载骨架屏、空状态、未登录状态、错误重试。
- 登录：在应用内全屏打开**淘宝官方 H5 登录页**，用手机号 + 短信验证码登录，登录完成后自动回到首页。
- 退出登录：清除应用内淘宝/菜鸟网页的 Cookie 与网页存储。
- 桌面长按图标有静态快捷方式「出示身份码」，直接打开全屏身份码。
- 跟随系统浅色/深色模式。

## 工作方式与隐私

- 身份码和包裹信息全部来自官方页面（`pages-fast.m.taobao.com` 的 identity-code / m-end-school-tab 页面，失败时回退到 `page.cainiao.com` 的身份码页面）。官方页面在应用界面下方的 WebView 中运行，应用读取页面上已显示的条码图片和文字，重新排版为卡片。
- 不生成、不伪造任何码值；读不到就显示加载失败或「查看官方列表」。
- 应用本身不保存账号、Cookie、身份码或包裹信息；登录状态只存在于系统 WebView 的 Cookie 中。
- 只申请 `INTERNET` 权限，`allowBackup=false`，仅允许 taobao / tmall / alipay / cainiao / alibaba 的 HTTPS 页面在应用内导航。

## 构建

GitHub Actions（`.github/workflows/build.yml`）：JDK 17、Gradle 8.7、AGP 8.5.2、Kotlin 1.9.24、compileSdk/targetSdk 34、minSdk 26。每次推送到 `main` 会构建 debug APK，产物名 `pickup-debug-apk`。

## 致谢与许可

页面识别逻辑（登录检测、身份码图片定位、官方刷新按钮恢复、包裹列表定位、登录页外框隐藏）改编自
[HandyCode](https://github.com/xianhe51920/handycode) 项目的 `official-identity.js`、`cainiao-layout.js`、`taobao.html`、`taobao-login-chrome.js`，
其以 MIT 许可证发布（Copyright (c) 2026 HandyCode contributors），完整许可证见 `third_party/HandyCode-LICENSE.txt`。
改编文件：`app/src/main/assets/pickup-extract.js`、`app/src/main/assets/login-chrome.js`。
