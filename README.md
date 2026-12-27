# mySIM

离线的 SIM / eSIM 卡片管理应用，界面使用 [miuix](https://github.com/compose-miuix-ui/miuix) 组件。

<p>
<img src="docs/home.png" width="240" alt="主页">
<img src="docs/detail.png" width="240" alt="卡片详情">
</p>

截图为旧版示例，使用模拟数据。

## 功能

- 记录运营商、号码、ICCID、EID、备注等资料，可读取系统中的 SIM 信息
- 套餐信息、余额、到期提醒与续期记录
- 持有成本按月汇总，每张卡同时显示每期费用、日均、月均和年均成本
- 通过扫码、图片或手动录入 eSIM 激活信息。识别带或不带 `LPA:` 前缀的激活码，重新生成二维码时统一带上前缀
- 备份导入与导出，可用密码加密（AES-256-GCM，PBKDF2-HMAC-SHA256）
- 首页默认隐藏号码中间几位，点眼睛可切换并记住显示方式。激活码、二维码和扫码页面禁止截屏

应用不申请联网权限，数据只保存在本机。

## 状态

[下载 mySIM 2.2.0 正式版](https://github.com/XoeAsh/mySIM/releases/download/v2.2.0/mySIM-2.2.0.apk)。支持 Android 8.0 及以上，磨砂与玻璃效果需要 Android 13 及以上。

正式版包名为 `top.isld.mysim`。升级前建议从旧版导出备份并保留原件。2.2.1 可导入旧版备份。没有充值保号流水时导出第 5 版备份，2.2.0 也能读取。含充值保号流水时导出第 6 版备份，需要 2.2.1 或更高版本。

旧数据沿用最后保存的每期费用和计费周期。免费卡的计费周期为默认每月时，优先沿用原续期周期。余额、到期日和历史流水保留。新版不再保存原先的购卡费、额外支出和资费变更表。

## 构建

需要 JDK 21、Gradle 9.7.1、Android SDK Platform 37.2 与 Build-Tools 37.0.0，并设置 `ANDROID_HOME`。

```sh
gradle testDebugUnitTest lintDebug assembleRelease
```

正式版签名从 `MYSIM_KEYS` 指向的目录读取 `mysim.p12` 与 `mysim.pass`。没有密钥时 `assembleRelease` 产出未签名的包。`build.sh` 是作者在 ARM 设备上构建时用的包装脚本，一般不需要。

## 第三方

- [miuix](https://github.com/compose-miuix-ui/miuix)，Apache-2.0，许可全文见 [`LICENSE-miuix.txt`](app/src/main/assets/LICENSE-miuix.txt)
- [ZXing](https://github.com/zxing/zxing)、AndroidX、kotlinx.serialization，Apache-2.0

## 许可

Copyright (C) 2026 XoeAsh

本项目以 [GNU AGPL-3.0](LICENSE) 发布。你可以使用、修改和再发布，但须保留版权声明，并以同一协议向接收者提供完整源码；修改后作为网络服务提供时同样如此。上面列出的第三方组件沿用各自的许可。

## 独立预览版

使用 `assemblePreview` 构建。预览版包名为 `top.isld.mysim.preview`，与正式版分开安装。两者不自动同步数据，导入备份只新增卡片，跳过相同 ID 或 ICCID。首次打开预览版时有 5 张模拟卡，可在设置中移除。

## 使用说明

- 在卡片编辑页填写周期、币种和每期费用。打开「有到期日」后可设置到期日期、提前提醒、续期方式和备注。日程只列出到期事项。
- 每张卡默认从原到期日顺延，也可以从操作当天起算。续期一次推进一个周期，天数按固定天数计算，月和年按自然月、自然年计算。「记录续期」直接沿用卡片资料中的续期方式。从操作当天起算时，可选择持有日至今天之间的日期补记。
- 「记录续期」中，正数从余额扣除，负数表示充值保号，留空或填 0 时余额不变。输入 `-10` 或输入 `10` 后点输入框左侧的「±」，确认后余额增加 10。首次充值时未填的余额按 0 计算。这里只更新本机记录。
- 「快速续期」使用卡片保存的方式和周期，操作日期固定为今天。首次点按预览结果，4 秒内再次点按确认。已填余额时扣除每期费用，余额不足则取消操作。未填余额时只更新到期日和记录。长期有效的卡不显示续期入口。
- 在卡片详情点「流水记录」查看历史，点单条流水可修改日期和备注。删除前会提示到期日和余额的变化。手动校准余额后，删除旧流水不会再改变余额。已归档卡片的流水只读。
- 「持有成本」只统计当前有效、未归档的卡片。顶部按币种列出月合计，下方每张卡一行，显示原始费用和周期，以及按一年 365 天、12 个月折算的日均、月均和年均费用。余额扣款和历史记录不影响费率。
- 添加或编辑卡片时输入运营商名称，会在 Logo 为空时自动匹配最相似的预设。手动选择的 Logo 不会被自动替换。也可点按“运营商 Logo”手动搜索，或从相册选择。预设按文件名及别名索引，选择时请核对图案。选择图标不会改写运营商名称，图标随卡片一起备份。
- 未选择运营商图标且没有匹配到预设时，使用 mySIM 应用图标。
- 「设置」中的「主题设置」提供浅色和深色预览、跟随系统、Monet 配色、界面缩放和底栏样式。Android 13 及以上还可切换模糊效果。页面布局参考 [KernelSU 的 miuix 主题页](https://github.com/tiann/KernelSU/blob/v3.3.2/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/colorpalette/ColorPaletteScreenMiuix.kt)。
- 切到后台后会收起已展开的激活码和二维码。首页号码的显示选择保持不变。

预设库来自用户提供的图片，图标及商标归各自权利人所有。图片位于 `app/src/main/assets/operator_logos/`，每个图标只存一份，宽高均不超过 144 像素。旁边的 `operator_logos.tsv` 按行记录文件名和可选别名，用制表符分隔。
