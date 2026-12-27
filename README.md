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
- 套餐信息、余额、到期提醒，以及续期、充值和支出记录
- 按币种统计成本，资费变动不改写过去的费用
- 通过扫码、图片或手动录入 eSIM 激活信息，并可重新生成二维码
- 备份导入与导出，可用密码加密（AES-256-GCM，PBKDF2-HMAC-SHA256）
- 默认隐藏号码中间几位；激活码、二维码和扫码页面禁止截屏

应用不申请联网权限，数据只保存在本机。

## 状态

2.2.0-preview.2。Android 8.0 及以上可安装，磨砂与玻璃效果需要 Android 13 及以上。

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

## 独立预览版

在 ARM 开发环境中运行 `./build.sh testDebugUnitTest lintDebug assemblePreview`。生成的 `app/build/outputs/apk/preview/app-preview.apk` 使用包名 `top.isld.mysim.preview`，与 QA 分开安装。debug 仍与原 QA 共用包名，体验本分支请安装 preview。

首次打开预览版会展示 5 张模拟卡。“设置”中的“移除预览示例”只移除示例。预览版能读旧版备份，新导出使用第 4 版格式，旧 QA 不能读取。请保留原始备份。数据和更改不会自动同步到其他版本。

- 主页保留简洁的成本统计入口，按币种汇总累计成本。点按首页数字可切换卡片筛选。
- 日程分别列出逾期、今天、未来 7 天和之后 23 天的任务。预计扣费只看明天起 30 天内的自动计费。
- 在「有效期与续期」中打开「有到期日」，可设置到期日期、提前提醒和续期方式备注。关闭后按长期有效处理。
- 续期使用计费周期，可从原到期日或今天起算，也可指定新日期。续期时可从已填写的余额中扣款，留空不扣，扣款不会重复计入成本或实付。
- 充入余额的流水只计入实付，旧流水保留原口径，可在详情中编辑。自动累计开关从明天开始的账期生效。
- 归档保留原卡和流水，恢复后按原规则补算有效期内的费用。旧版的保号记录仍可查看，原保号周期不再生成独立提醒。
- 添加或编辑卡片时输入运营商名称，会在 Logo 为空时自动匹配最相似的预设；已有 Logo 时不替换。也可点按“运营商 Logo”手动搜索，或从相册选择。预设按文件名及别名索引，选择时请核对图案。选择图标不会改写运营商名称，图标随卡片一起备份。
- 可在设置中挑选默认运营商图标，名称没有匹配结果时显示该图标。

预设库来自用户提供的图片，图标及商标归各自权利人所有。图片位于 `app/src/main/assets/operator_logos/`，每个图标只存一份，宽高均不超过 144 像素。旁边的 `operator_logos.tsv` 按行记录文件名和可选别名，用制表符分隔。
