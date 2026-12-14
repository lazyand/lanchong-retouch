# 懒虫调色 · macOS 端

基于 VeraRetouch 官方 macOS 源码的汉化版本，SwiftUI + MLX 本地推理。

- 工程：`VeraRetouch.xcodeproj`（Xcode 26，macOS 15.2+）
- 四模式：自动调色 / 风格调色 / 参数调色 / 参考图调色
- 性能：M4 Air 约 7.5 秒一张（官方数据）

## 构建

见 [docs/build-macos.md](../../docs/build-macos.md)。

## 权重

权重放 `VeraRetouchCore/model/`（已忽略），获取方式见
[docs/model-policy.md](../../docs/model-policy.md)。

## 目录说明

| 目录 | 内容 |
|---|---|
| `VeraRetouch App/` | 应用层 SwiftUI 视图与 ViewModel |
| `VeraRetouchCore/` | 核心推理逻辑 |
| `Video/` | 相机与视频帧处理 |
| `Configuration/` | Build.xcconfig |

> 目录与工程名沿用上游 `VeraRetouch` 命名，便于与上游 diff 和合入补丁；
> 对外中文名在 `Info.plist` 与界面文案中体现。
