# mySIM

离线的 SIM / eSIM 卡片管理应用，界面使用 [miuix](https://github.com/compose-miuix-ui/miuix) 组件。

<p>
<img src="docs/home.png" width="240" alt="主页">
<img src="docs/cost.png" width="240" alt="成本统计">
<img src="docs/detail.png" width="240" alt="卡片详情">
</p>

截图中均为模拟数据。

## 功能

- 记录运营商、号码、ICCID、EID、备注等资料，可读取系统中的 SIM 信息
- 到期与保号提醒，续期、充值、保号流水
- 按币种统计成本，资费变动不改写过去的费用
- 通过扫码、图片或手动录入 eSIM 激活信息，并可重新生成二维码
- 备份导入与导出，可用密码加密（AES-256-GCM，PBKDF2-HMAC-SHA256）
- 默认隐藏号码中间几位；激活码、二维码和扫码页面禁止截屏

应用不申请联网权限，数据只保存在本机。

## 状态

2.0.0 仍在测试。Android 8.0 及以上可安装，磨砂与玻璃效果需要 Android 13 及以上。

## 构建

需要 JDK 21、Gradle 9.7.1、Android SDK Platform 37.2 与 Build-Tools 37.0.0，并设置 `ANDROID_HOME`。

```sh
gradle testDebugUnitTest assembleDebug
```

正式版签名从 `MYSIM_KEYS` 指向的目录读取 `mysim.p12` 与 `mysim.pass`；没有密钥时 `assembleRelease` 产出未签名的包。`build.sh` 是作者在 ARM 设备上构建时用的包装脚本，一般不需要。

## 第三方

- [miuix](https://github.com/compose-miuix-ui/miuix)，Apache-2.0，许可全文见 [`LICENSE-miuix.txt`](app/src/main/assets/LICENSE-miuix.txt)
- [ZXing](https://github.com/zxing/zxing)、AndroidX、kotlinx.serialization，Apache-2.0

## 许可

Copyright (C) 2026 XoeAsh

本项目以 [GNU AGPL-3.0](LICENSE) 发布。你可以使用、修改和再发布，但须保留版权声明，并以同一协议向接收者提供完整源码；修改后作为网络服务提供时同样如此。上面列出的第三方组件沿用各自的许可。
