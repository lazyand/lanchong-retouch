# macOS 端构建说明

基于 VeraRetouch 官方 macOS 源码汉化改名，界面中文，风格标签保留英文（作为模型提示词）。

- 项目位置：`apps/macos/`
- 工程文件：`apps/macos/VeraRetouch.xcodeproj`
- 部署目标：macOS 15.2（Xcode 26 实测可编译）

## 步骤

1. 下载模型权重（二选一）：
   - 全精度（约 2.3 GB）：<https://huggingface.co/Gyh68/ml-VeraRetouch>
   - int8 版（约 1.1 GB，效果略降）：<https://huggingface.co/Gyh68/ml-VeraRetouch-int8>
2. 把权重目录改名为 `model`，放到 `apps/macos/VeraRetouchCore/model/`
   （与 `VeraRetouchCore.swift` 同级；该目录已被 `.gitignore` 忽略）。
3. Xcode 打开 `apps/macos/VeraRetouch.xcodeproj`，等 SwiftPM 依赖拉取完成
   （mlx-swift 0.21.2 / mlx-libraries 2.21.2 / swift-transformers 0.1.18）。
4. Signing & Capabilities 选自己的 Apple ID 个人团队；Bundle ID 冲突时改一个。
5. 目标选 My Mac，`Cmd+R` 运行。首次编译较慢。

> 也可用脚本 `apps/macos/get_pretrained_mlx_model.sh` 下载权重，参数见脚本 `--help`。

## 使用

四模式：自动调色 / 风格调色（英文描述效果最佳）/ 参数调色 / 参考图调色。
M4 Air 约 7.5 秒一张（官方数据）。

## 注意事项

- `apps/macos/VeraRetouch.xcodeproj/project.pbxproj` 中保留了上游的开发团队 ID，
  首次打开时请在 Xcode 里改成本机团队，不要提交自己的 `DEVELOPMENT_TEAM` 改动。
- 权重目录 `apps/macos/VeraRetouchCore/model/` 体积大，**永不入库**。
