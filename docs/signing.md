# 团队统一签名

本文说明 Android 签名为何必须统一、当前使用哪一把、以及如何验证签名一致。

---

## 1. 为什么必须统一签名

Android 用签名证书判定「是否同一个应用」。签名不同则无法覆盖安装：

```
INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package com.lanchong.app
signatures do not match newer version; ignoring!
```

对本项目这是**高风险操作**：卸载会删除 app 私有目录下的模型权重（约 1.8 GB），
重新导入耗时数分钟。因此所有机器必须使用同一把 keystore。

---

## 2. 当前使用的签名

| 项 | 值 |
|---|---|
| 文件路径 | `apps/android/keystore/lanchong-debug.jks` |
| 是否入库 | ✅ 是（团队共用，随仓库分发） |
| 格式 | JKS |
| 别名 alias | `androiddebugkey` |
| 主体 DN | `CN=Android Debug, O=Android, C=US` |
| 密钥算法 | RSA 2048 |
| 有效期 | 10000 天 |
| 适用范围 | **仅 debug / 内部测试**，禁止对外发布 |

### 证书指纹（用于核对是否为同一把）

```
SHA-256: 08:E1:9A:A0:B3:FD:35:C8:EF:A7:FF:5A:9C:B4:2D:C2:70:64:81:83:36:97:83:BF:EE:4E:66:DB:D2:31:8D:BB
SHA-1  : 3B:71:68:89:00:F3:08:20:53:67:AD:8B:7F:D6:96:49:BA:DA:28:EE
```

指纹是**公开信息**，只能用来确认「是不是同一把签名」，无法用于伪造。

> **为什么这把 keystore 可以入库**：它是自用 debug 签名，口令是 Android 生态的
> 公开惯例值，本身不构成安全边界；入库换取的是「任何机器、任何人克隆后都能构建出
> 可覆盖安装的 APK」，避免反复卸载重装丢权重。
>
> **代价必须清楚**：拿到本仓库的人都能签出能覆盖安装到测试机上的 APK。
> 因此这个签名**只用于内部测试机**，绝不能用于任何对外分发的版本。

---

## 3. 构建时的行为

`app/build.gradle.kts` 中：

```kotlin
signingConfigs {
    getByName("debug") {
        storeFile = rootProject.file("keystore/lanchong-debug.jks")
        // 口令见构建脚本
    }
}
```

- `debug` 构建**强制**使用该 keystore，文件缺失会直接构建失败（不再静默回退）。
- `release` **不使用**此签名，对外发布需另配 release keystore（见第 6 节）。

---

## 4. 验证签名一致

### 方法一：查看 keystore 指纹

```bash
keytool -list -v \
  -keystore apps/android/keystore/lanchong-debug.jks \
  -storepass android -alias androiddebugkey \
  | grep -E "SHA256:|SHA1:"
```

与第 2 节对照，一致即可。

### 方法二：查看已构建 APK 的签名（构建后必做）

```bash
$ANDROID_HOME/build-tools/35.0.0/apksigner verify --print-certs \
  apps/android/app/build/outputs/apk/debug/app-debug.apk \
  | grep -E "SHA-256 digest"
```

期望输出 `08e19aa0b3fd35c8efa7ff5a9cb42dc270648183369783bfee4e66dbd2318dbb`。

### 方法三：查看设备上已装应用的签名

```bash
adb shell dumpsys package com.lanchong.app | grep -A2 "signatures"
```

> 若与你的 APK 签名不一致，覆盖安装必然失败。

---

## 5. 常见问题

### Q: 构建报找不到 keystore

```bash
git pull          # keystore 随仓库分发，拉取即可
ls -l apps/android/keystore/lanchong-debug.jks
```

若确认文件存在仍报错，检查是否被本地 `.gitignore` 规则误拦（`git check-ignore -v <路径>`）。

### Q: 已经签名不一致了，只能卸载吗？

是的，Android 不支持「换签名覆盖安装」。若不想丢权重，先备份：

```bash
adb pull /sdcard/Android/data/com.lanchong.app/files/models ./models_backup
```

重装后推回，或直接重新导入 zip 包。

### Q: 这把 keystore 泄露了会怎样

因为它本就在公开仓库里，**默认视为已公开**。实际影响限于：有人能签出可覆盖安装到
测试机上的 APK。因此：

- 不要用它签任何对外发布的版本
- 测试机不要存放不可恢复的数据（本项目权重可重新导入，风险可控）

---

## 6. 对外发布（release）

**release 不使用统一 debug 签名。** 正式发布需单独生成强口令 keystore：

```bash
keytool -genkeypair -v \
  -keystore lanchong-release.jks \
  -storetype PKCS12 -keyalg RSA -keysize 4096 -validity 10000 \
  -alias lanchong -dname "CN=LanChong, O=LanChong, C=CN"
```

要求：

- **绝不入库**（`.gitignore` 已覆盖 `*.jks` 与 `signing.properties`）
- 口令存 1Password / Bitwarden 团队保险库，**不写在代码里**
- 离线备份（keystore 丢失 = 无法更新已发布应用）
- 若上架 Google Play，启用 Play App Signing 托管上传密钥

---

## 7. 新成员检查清单

- [ ] `git pull` 后确认 `apps/android/keystore/lanchong-debug.jks` 存在
- [ ] `keytool -list -v` 指纹与第 2 节一致
- [ ] 构建后 `apksigner verify --print-certs` 指纹一致
- [ ] 能覆盖安装到已装过团队版本的手机上，无需卸载
