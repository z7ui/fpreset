# 指纹复位器 · Fingerprint Reset

**三星 Galaxy 专用小工具 / A small tool for Samsung Galaxy**

<div align="center">

**语言 / Language**　[中文](#中文说明) ｜ [English](#english)

[![下载最新版 · Download latest](https://img.shields.io/badge/%E4%B8%8B%E8%BD%BD-Download%20APK-0E7490?style=for-the-badge&logo=android&logoColor=white)](https://github.com/z7ui/fpreset/releases)
[![使用说明](https://img.shields.io/badge/%E8%AF%B4%E6%98%8E-%E4%B8%AD%E6%96%87-7C3AED?style=for-the-badge)](#%E4%B8%AD%E6%96%87%E8%AF%B4%E6%98%8E)
[![Guide](https://img.shields.io/badge/Guide-English-7C3AED?style=for-the-badge)](#english)

</div>

---

## 中文说明

### 这是什么
用指纹进过三星「安全文件夹」之后的副作用：支付宝、银河证券这类金融 App 会误报 **「指纹信息已变更」**，指纹支付/登录全部失效。

本工具做的事很简单：在你离开安全文件夹之后，**替你按一次主用户指纹**，让系统重新确认身份，把指纹模板集合复位。银行 App 就能继续用指纹。

### 适用条件（缺一不可）
- **三星 Galaxy** 手机（One UI，带「安全文件夹」）
- **Root**（KernelSU / Magisk / APatch 均可）——只用来执行一条只读命令 `dumpsys fingerprint`
- **无障碍服务**——只用来判断你是否已离开安全文件夹，不读屏幕内容
- Android 9+

### 安装
1. 到 [Releases](https://github.com/z7ui/fpreset/releases) 下载最新 APK；
2. 安装后打开，按提示：
   - 点「**Root 权限**」→ 在系统弹窗里选**允许**；
   - 点「**去开启无障碍**」→ 打开「指纹复位器」的无障碍开关；
   - 建议把「电池优化」设为**不受限制**。
3. 之后正常使用：用指纹进过安全文件夹、再出来，会自动弹一次指纹框，按一下即可。

> 更新安装后，Android 会**重置无障碍授权**，需要重新开启一次——App 里会提示。

### 权限说明
| 权限 | 用途 |
| :--- | :--- |
| 生物识别 | 按一次指纹做复位，不读取指纹数据 |
| Root（可选） | 只执行 `dumpsys fingerprint`，判断是否用指纹进过安全文件夹 |
| 无障碍服务 | 判断是否进入/离开安全文件夹，不读屏幕、不操作其他应用 |
| 网络 | 仅用于「检查更新」，不上传任何数据 |

没有存储、联系人、短信、相机、位置、使用情况等其他权限。

### 常见问题
- **为什么更新后自动复位失效了？** Android 会在重装后重置无障碍，重新开启一次即可。
- **会不会一直弹？** 不会。只有「真的用指纹认证过安全文件夹」才触发一次，同一原因不会重复。
- **会耗电吗？** 亮屏时约 1% 单核占用，灭屏不轮询；日常约 0.3–0.5%/天。

---

## English

### What it does
After you enter Samsung **Secure Folder** with your fingerprint, finance apps such as Alipay or Galaxy Securities may wrongly report **“fingerprint information has changed”**, which disables fingerprint payment and login.

This tool does one thing: after you leave Secure Folder, it **verifies your main-user fingerprint once**, so the system re-confirms your identity and resets the fingerprint template set. Banking apps work again.

### Requirements
- **Samsung Galaxy** phone (One UI with Secure Folder)
- **Root** (KernelSU / Magisk / APatch) — only to run one read-only command `dumpsys fingerprint`
- **Accessibility service** — only to detect leaving Secure Folder; screen content is never read
- Android 9+

### Install
1. Download the latest APK from [Releases](https://github.com/z7ui/fpreset/releases).
2. Open the app and follow the prompts:
   - Tap **Root access** → choose **Allow** in the system dialog;
   - Tap **Enable accessibility** → turn on the service for Fingerprint Reset;
   - Recommended: set Battery optimization to **Unrestricted**.
3. That is it. After you enter Secure Folder with your fingerprint and leave, a fingerprint prompt appears once — touch the sensor.

> After an app update, Android resets accessibility permission. Re-enable it once; the app will remind you.

### Permissions
| Permission | Purpose |
| :--- | :--- |
| Biometrics | One fingerprint verification for the reset; fingerprint data is never read |
| Root (optional) | Runs only `dumpsys fingerprint` to detect Secure Folder fingerprint use |
| Accessibility service | Detects entering/leaving Secure Folder; no screen reading, no control of other apps |
| Network | Only for “Check for updates”; nothing is uploaded |

No storage, contacts, SMS, camera, location or usage access permissions.

### FAQ
- **Auto reset stopped working after an update.** Android resets accessibility after reinstalling; enable it again.
- **Will it keep popping up?** No. It triggers only when Secure Folder was really entered with a fingerprint, once per event.
- **Battery impact?** About 1% of one core while the screen is on, none while off — roughly 0.3–0.5% per day.

---

<div align="center">

**作者 / Author: z7ui × DeepSeek**　·　[Blog](https://www.z7ui.cn/)　·　[Issues](https://github.com/z7ui/fpreset/issues)

</div>
