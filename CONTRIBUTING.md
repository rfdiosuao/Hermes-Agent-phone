# 贡献指南

感谢你帮助改进 Hermes-Agent-Phone。建议先创建 Issue，说明设备、Android 版本、复现步骤和期望行为；较大的功能请在编码前确认边界。

## 本地开发

环境要求：JDK 17、Android SDK 36，以及可用的 Android 模拟器或测试设备。

```bash
git clone https://github.com/rfdiosuao/Hermes-Agent-phone.git
cd Hermes-Agent-phone
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

Windows 使用 `gradlew.bat`。

## 提交要求

- 一个 PR 只解决一个明确问题。
- 涉及设备操作时，说明 Android 版本、厂商 ROM 和授权状态。
- 涉及 HTTP API 时，补充请求、响应和错误处理说明。
- 涉及 UI 时，提供截图或录屏；不要包含联系人、聊天记录等隐私数据。
- 不得提交 API Key、真实 Token、签名密钥或生产配置。
- 新增行为应尽量补充测试，并确保 Debug APK 可以构建。

## Pull Request

PR 描述应包含：问题背景、解决方式、验证命令、设备测试结果和残余风险。影响原项目通用能力的修复，也建议评估是否应先贡献到上游 ApkClaw。
