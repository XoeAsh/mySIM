# mySIM

简体中文 · [English](README.en.md)

把实体卡和 eSIM 放进同一个离线卡包。打开首页就能看到哪张卡即将到期、装在哪个卡槽、已经持有多久。换手机时，修改一次 eSIM 载体的绑定，就能更新相关卡片。

**[下载最新版 APK](https://github.com/XoeAsh/mySIM/releases/latest)** · [使用指南](docs/guide.md) · [更新记录](https://github.com/XoeAsh/mySIM/releases) · [反馈问题](https://github.com/XoeAsh/mySIM/issues)

Android 8.0 及以上 · 无需注册 · Root 可选 · 简体中文、繁體中文、English

## 添加第一张卡

1. 点首页的「＋」，手动录入或选择「读取系统 SIM 卡」。核对运营商、区号和号码。读卡时如发现号码或 ICCID 重复，会先提示确认。
2. 实体卡选「设备卡槽」，eSIM 选「eSIM 载体」。在「设置 → 设备管理」里可以先取名，稍后再补 IMEI 或 EID。
3. 有期限的卡打开「有到期日」，填写日期、续期周期和费用。在「设置 → 提醒」统一设置提前天数和提醒时间。

## 日常使用

| 想做什么 | 操作 |
| --- | --- |
| 找快到期的卡 | 首页按到期日从早到晚排列，过期卡在前。长期有效的卡排在最后，持有天数少的在前。可按号码、运营商、设备名、载体名或备注搜索。 |
| 记录续期 | 在卡片详情点「记录续期」。金额为正数时扣余额，负数时记充值，填 0 只更新有效期。也可用「快速续期」按已填周期和费用操作。 |
| 看持有成本 | 按币种查看月合计，每张卡显示每期费用及日均、月均、年均成本。 |
| 更换卡槽 | 在「设备管理」里编辑 eSIM 载体的绑定。未归档的关联资料一起更新，实体卡保持独立。 |
| 复制编号 | 在详情页「高级信息」里点按 ICCID、EID、IMEI、Carrier ID 或 MCC / MNC。 |
| 保存激活资料 | 扫码、从图片识别或手动填写，之后可在详情页生成激活二维码。 |
| 批量管理 | 长按首页卡片，选择编辑或批量归档、删除。 |

### 归档与恢复

归档会保留卡片和流水，暂停提醒并从成本统计中移除。归档时的 EID 和 IMEI 会固定下来，之后改名、换绑或删除设备都不会改写历史编号。

在「设置 → 已归档」恢复卡片时，mySIM 会用保存的编号匹配当前设备库。找不到可用设备或绑定冲突时，应用会提示清除这张卡的设备编号，确认恢复后可重新选择设备。卡片和流水仍会保留。旧版归档以升级时已保存的编号为准。

### 最近到期小组件

在「工具」点「添加小组件」，即可从桌面查看下一张到期的卡。小组件最小占 2×1 格，放大后还会显示设备名和持有天数。点按卡片进入详情。[查看布局示例和隐私说明](docs/guide.md#最近到期小组件)

### 外部工具

「工具」页会显示手机上安装的 [EasyEUICC](https://github.com/moon-cacke/OpenEUICC#readme) 和 [SIM Air](https://github.com/ken-0819/SIM-Air) 的图标，点按即可启动。未安装时显示内置图标，点按打开项目页。mySIM 只记录本地资料，续期不会向运营商付款，换绑也不会改动芯片上的配置。

## 功能开关

「设置 → 功能 → 功能开关」可关闭设备管理或回收站，两项默认开启。关闭设备管理后，每张卡可单独手填设备信息。回收站可保留 7 或 30 天，关闭后删除的卡片无法恢复。

## 隐私与备份

- 仅在「设置 → 关于 → 检查更新」主动查询 GitHub，不上传卡片资料。号码默认隐藏中间几位，可开启「始终禁止截屏」。外部链接由浏览器或其他应用打开。
- 日历同步默认关闭。启用后，选定的系统日历会记录卡片标题和到期日，日历账户可能将事件同步到云端。
- 换机或升级前，可在「设置 → 备份与恢复」导出卡片。可选择密码加密和是否包含激活信息。换机请选「导出所有卡片及设置」，在新机用「完整恢复」导入。完整包包含设备库、回收站、保密资料和设置，必须加密。请妥善保管密码并在导入后核对绑定。

正式版包名为 `top.isld.mysim`，可覆盖同签名旧版。Preview 使用 `top.isld.mysim.preview`，数据和权限相互独立。

## 从源码构建

准备 JDK 21、Gradle 9.7.1、Android SDK Platform 37.2 和 Build-Tools 37.0.0。设置 `ANDROID_HOME`，在仓库根目录执行以下命令。

```sh
gradle testDebugUnitTest lintDebug assembleRelease
```

正式版产物位于 `app/build/outputs/apk/release/`。`MYSIM_KEYS` 指向签名目录，内含 `mysim.p12` 和 `mysim.pass`。没有签名材料时生成未签名 APK。可使用 `gradle assemblePreview` 构建独立预览版。

## 许可与致谢

Copyright © 2026 XoeAsh · [GNU GPL-3.0](LICENSE)

「设置 → 关于」提供版本信息、源码、使用指南和离线许可全文。

界面使用 [miuix](https://github.com/compose-miuix-ui/miuix)（[许可全文](app/src/main/assets/LICENSE-miuix.txt)）。项目还使用 AndroidX、[ZXing](https://github.com/zxing/zxing)、[kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) 和 [libphonenumber](https://github.com/google/libphonenumber) 区号数据。主题设置页参考了 [KernelSU](https://github.com/tiann/KernelSU/blob/v3.3.2/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/colorpalette/ColorPaletteScreenMiuix.kt)。工具图标来自 EasyEUICC v1.7.2-unpriv 和 SIM Air 3.0.0。相关图标和商标归各自权利人所有。
