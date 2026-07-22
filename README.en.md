<div align="center">

<a href="README.md">简体中文</a> · <strong>English</strong>

# 🤖 Hermes-Agent-Phone

**AI-powered Android automation through an authenticated HTTP API.**

[Releases](https://github.com/rfdiosuao/Hermes-Agent-phone/releases) · [Contributing](CONTRIBUTING.md) · [Security](SECURITY.md)

</div>

> [!CAUTION]
> Use this project only on devices you own or are explicitly authorized to control. Never expose the LAN API directly to the public internet. Treat API tokens, model keys, screenshots, and UI data as sensitive.

## Capabilities

- Execute natural-language tasks with an on-device agent
- Save successful action sequences as reusable workflow templates
- Integrate through REST endpoints protected by `X-APKCLAW-TOKEN`
- Capture screenshots and inspect the Android accessibility tree
- Perform taps, swipes, text input, long presses, and application navigation
- Connect Hermes, Claude Code, Python clients, Cursor, Coze, Dify, and other tools
- Work with DingTalk, Feishu, QQ, Discord, Telegram, and WeChat channels

## Quick Start

1. Download the latest APK from [Releases](https://github.com/rfdiosuao/Hermes-Agent-phone/releases) and install it on Android 9+.
2. Enable Accessibility Service, notifications, overlay permission, battery exemption, and file access as needed.
3. Configure an OpenAI-compatible or supported model endpoint in **Settings → LLM Config**.
4. Generate an API token in **Settings → API Token**.
5. Enable **Settings → LAN Config** and note the local URL, such as `http://192.168.1.100:9527`.

## Agent API

All `/api/agent/*` and `/api/tool/*` requests require the token header.

```bash
curl -X POST "http://192.168.1.100:9527/api/agent/execute_task" \
  -H "Content-Type: application/json" \
  -H "X-APKCLAW-TOKEN: YOUR_TOKEN" \
  -d '{"task":"Open Settings and lower the screen brightness"}'
```

Core endpoints:

| Method | Endpoint | Purpose |
| --- | --- | --- |
| `POST` | `/api/agent/execute_task` | Execute a natural-language task |
| `GET` | `/api/agent/status` | Read agent status |
| `POST` | `/api/agent/cancel_task` | Cancel the current task |

Workflow template endpoints let clients list, create, and directly execute previously successful flows to reduce model usage and improve repeatability.

## Hermes Integration

The repository includes Hermes-compatible skills under [`skills/`](skills/). Copy the recommended phone-control skill into your Hermes skills directory, configure the device URL and token, and invoke it from the Hermes CLI.

## Build

```bash
./gradlew assembleDebug
```

Windows:

```powershell
.\gradlew.bat assembleDebug
```

## Contributing and Security

- Read [`CONTRIBUTING.md`](CONTRIBUTING.md) before changing API behavior.
- Report vulnerabilities through [`SECURITY.md`](SECURITY.md), not a public issue.
- Never commit real model keys, device tokens, screenshots, or personal UI data.

## License

[Apache License 2.0](LICENSE)
