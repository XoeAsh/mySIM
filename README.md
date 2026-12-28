# mySIM

**把实体卡和 eSIM 放进同一个 Android 卡包。** 打开首页就能看到每张卡装在哪台设备上、还有几天到期，以及已经持有多久。需要保号时，查看之前记下的操作方式，办完后再记一笔续期。

**[下载已发布的正式版 APK](https://github.com/XoeAsh/mySIM/releases/latest)** · [全部版本](https://github.com/XoeAsh/mySIM/releases) · [使用指南](docs/guide.md)

Android 8.0 及以上 · 无需注册 · 离线使用 · Root 可选

## 从第一张卡开始

1. **添加卡片**　点首页的「＋」，手动填写，或点「读取系统 SIM 卡」。核对运营商、区号和号码，再保存。
2. **标记设备**　实体卡直接选设备卡槽，eSIM 选择载体后自动显示绑定的卡槽。可在「设置 → 设备管理」里先取名，稍后补充编号。
3. **设置到期提醒**　打开「有到期日」，填写日期、续期周期和费用。在「设置 → 提醒」统一选择提前天数和通知时间。长期有效的卡可以跳过这一步。

## 日常使用

| 想做什么 | 在哪里操作 |
| --- | --- |
| 找到快到期的卡 | 首页按到期日排序，点「30 天内待办」筛选。也可以搜索运营商、手机号、设备名或备注。 |
| 记录保号或续费 | 卡片详情里点「记录续期」。正数扣余额，负数记充值，填 0 只更新有效期。 |
| 看每月养卡花费 | 点「持有成本」，按币种查看月合计，以及每张卡的每期费用和日均、月均、年均成本。 |
| 给可插拔 eSIM 换设备 | 在「设备管理 → eSIM 载体」中选中载体，更改绑定卡槽。关联的 eSIM 资料一起更新，实体卡不受影响。 |
| 复制卡片编号 | 在详情页「高级信息」里点按 ICCID、EID、IMEI、Carrier ID 或 MCC / MNC。 |
| 保存激活信息 | 扫码、从图片识别或手动输入激活码，需要时在详情页重新生成二维码。 |
| 整理不用的卡 | 长按首页卡片进入批量管理。归档后保留流水并暂停提醒，可从设置恢复。 |

mySIM 记录你已经完成的操作。续期不会向运营商付款，迁移 EID 也只会修改卡包里的记录。需要管理芯片上的 eSIM 配置时，可以从「工具」打开 EasyEUICC。同一页也提供 SIM Air 入口。

界面支持简体中文、繁體中文和英语，可跟随系统切换。「设置 → 主题设置」提供浅色、深色和 Monet 配色，Android 13 及以上还可使用模糊效果。

## 数据与备份

- **本机保存**　mySIM 不申请联网权限。号码默认隐藏中间几位，可在设置中开启「始终禁止截屏」。
- **日历同步**　默认关闭。开启后，卡片标题和到期日会写入选定的系统日历。该日历的账户可能把事件同步到云端。
- **换机或升级**　在「设置 → 备份与恢复」导出卡片，可选择密码加密及是否包含 eSIM 激活信息。请妥善保存密码。设备库仅保存在本机。卡片备份包含已填写的 IMEI 和 EID，换机后请核对设备名称和绑定。

正式版包名为 `top.isld.mysim`，可覆盖安装同签名的旧正式版。Preview 使用独立包名 `top.isld.mysim.preview`，两者的资料和授权相互独立。

更多操作见[读卡、设备管理、续期与备份指南](docs/guide.md)。

## 从源码构建

准备 JDK 21、Gradle 9.7.1、Android SDK Platform 37.2 和 Build-Tools 37.0.0，设置 `ANDROID_HOME` 后，在仓库根目录执行以下命令。

```sh
gradle testDebugUnitTest lintDebug assembleRelease
```

正式版产物位于 `app/build/outputs/apk/release/`。签名目录由 `MYSIM_KEYS` 指定，包含 `mysim.p12` 和 `mysim.pass`。没有签名材料时会生成未签名 APK。需要独立安装的测试包时可运行 `gradle assemblePreview`。

## 许可与致谢

Copyright © 2026 XoeAsh · [GNU GPL-3.0](LICENSE)

在「设置 → 关于」可查看当前版本、项目源码和许可全文。

界面使用 [miuix](https://github.com/compose-miuix-ui/miuix)（[许可全文](app/src/main/assets/LICENSE-miuix.txt)）。项目还使用 AndroidX、[ZXing](https://github.com/zxing/zxing)、[kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) 和 [libphonenumber](https://github.com/google/libphonenumber) 的区号数据。上述组件采用 Apache-2.0 许可。主题设置页的布局参考了 [KernelSU](https://github.com/tiann/KernelSU/blob/v3.3.2/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/colorpalette/ColorPaletteScreenMiuix.kt)。运营商图标和商标归各自权利人所有。
