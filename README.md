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
进出三星「安全文件夹」之后的副作用：支付宝、银河证券这类金融 App 会误报 **「指纹信息已变更」**，指纹支付/登录全部失效。

本工具做的事很简单：在你离开安全文件夹之后，**替你按一次主用户指纹**，让系统重新确认身份，把指纹模板集合复位。银行 App 就能继续用指纹。**用密码进入安全文件夹的路径也覆盖**——不再只看指纹计数。

### 适用条件（缺一不可）
- **三星 Galaxy** 手机（One UI，带「安全文件夹」）
- **Root**（KernelSU / Magisk / APatch 均可）——只用来执行只读命令 `dumpsys fingerprint` / `dumpsys activity`
- **无障碍服务**——只用来检测 `topResumedActivity` 的前台用户是否离开 u150，不读屏幕内容
- Android 9+

### 安装
1. 到 [Releases](https://github.com/z7ui/fpreset/releases) 下载最新 APK；
2. 安装后打开，按提示：
   - 点「**Root 权限**」→ 在系统弹窗里选**允许**；
   - 点「**去开启无障碍**」→ 打开「指纹复位器」的无障碍开关；
   - 建议把「电池优化」设为**不受限制**。
3. 之后正常使用：进过安全文件夹、离开后会自动弹一次主用户指纹框，按一下即可。密码进入也会触发；复位失败会自动重试，仍失败则等下次解锁再补一次。

> 更新安装后，Android 会**重置无障碍授权**，需要重新开启一次——App 里会提示。

### 权限说明
| 权限 | 用途 |
| :--- | :--- |
| 生物识别 | 按一次指纹做复位，不读取指纹数据 |
| Root（可选） | 只执行只读命令 `dumpsys fingerprint` / `dumpsys activity`，判断是否进出安全文件夹 |
| 无障碍服务 | 前台 Activity 变化时检测 `u150`，不读屏幕、不操作其他应用 |
| 前台服务（specialUse） | 防 Samsung Freecess 冻结后台轮询；不申请通知权限，通知不进抽屉 |
| 网络 | 仅用于「检查更新」，不上传任何数据 |

没有存储、联系人、短信、相机、位置、使用情况等其他权限。

### 常见问题
- **为什么更新后自动复位失效了？** Android 会在重装后重置无障碍，重新开启一次即可。
- **会不会一直弹？** 不会。只在从安全文件夹用户 `u150` 回到主用户时触发一次；里面切聊天软件仍是 `u150`，不会触发。失败最多自动重试一次，仍失败等下次解锁。
- **为什么有个前台服务？** Samsung Freecess 约 1 分钟会冻结普通后台进程，导致离开安全文件夹也不检测。`specialUse` 前台服务让系统跳过冻结；不申请通知权限。
- **`cmd activity get-current-user` 为什么不用？** 在 Secure Folder 里它仍返回 0；必须看 `topResumedActivity` 的 `u150`。
- **会耗电吗？** 亮屏时 2 秒轮询指纹计数 + 前台 Activity，灭屏不跑 dumpsys；前台服务无通知权限。

---

## English

### What it does
After you enter/leave Samsung **Secure Folder**, finance apps such as Alipay or Galaxy Securities may wrongly report **“fingerprint information has changed”**, which disables fingerprint payment and login.

This tool does one thing: after you leave Secure Folder, it **verifies your main-user fingerprint once**, so the system re-confirms your identity and resets the fingerprint template set. Banking apps work again. **Password-unlocked Secure Folder sessions are covered too** — no longer fingerprint-counter only.

### Requirements
- **Samsung Galaxy** phone (One UI with Secure Folder)
- **Root** (KernelSU / Magisk / APatch) — read-only `dumpsys fingerprint` / `dumpsys activity`
- **Accessibility service** — reads foreground activity user (`u150` vs main user); screen content is never read
- Android 9+

### Install
1. Download the latest APK from [Releases](https://github.com/z7ui/fpreset/releases).
2. Open the app and follow the prompts:
   - Tap **Root access** → choose **Allow** in the system dialog;
   - Tap **Enable accessibility** → turn on the service for Fingerprint Reset;
   - Recommended: set Battery optimization to **Unrestricted**.
3. That is it. After leaving Secure Folder, a main-user fingerprint prompt appears once — touch the sensor. Password-unlocked sessions also trigger; transient failures retry once, then again on the next unlock.

> After an app update, Android resets accessibility permission. Re-enable it once; the app will remind you.

### Permissions
| Permission | Purpose |
| :--- | :--- |
| Biometrics | One fingerprint verification for the reset; fingerprint data is never read |
| Root (optional) | Read-only `dumpsys fingerprint` / `dumpsys activity` to detect entering/leaving Secure Folder |
| Accessibility service | Detects `u150` foreground activity user; no screen reading, no control of other apps |
| Foreground service (specialUse) | Prevents Samsung Freecess from freezing background polling; no notification permission requested |
| Network | Only for “Check for updates”; nothing is uploaded |

No storage, contacts, SMS, camera, location or usage access permissions.

### FAQ
- **Auto reset stopped working after an update.** Android resets accessibility after reinstalling; enable it again.
- **Will it keep popping up?** No. It triggers only when foreground user leaves `u150` (Secure Folder) for the main user; switching apps inside Secure Folder stays `u150`.
- **Why a foreground service?** Samsung Freecess freezes ordinary background apps after about a minute. A `specialUse` FGS is skipped by Freecess; no notification permission is requested.
- **Does it use `cmd activity get-current-user`?** No: it still returns 0 inside Secure Folder. This app inspects `topResumedActivity`'s `u150` instead.
- **Battery impact?** 2-second polling of fingerprint counter + foreground activity while screen is on; no dumpsys while off.

---

<div align="center">

**作者 / Author: z7ui × DeepSeek**　·　[Blog](https://www.z7ui.cn/)　·　[Issues](https://github.com/z7ui/fpreset/issues)

</div>
