# Nanobot 语音服务

使用 Node.js 22 或更新版本，开发阶段在这个目录独立运行。服务默认监听本机的 8788 端口。

```sh
cd voice-server
read -rs 'MINIMAX_API_KEY?MiniMax API Key: '
export MINIMAX_API_KEY
npm start
```

上述命令使用 macOS 默认的 zsh，输入不会回显。API Key 只保留在服务端进程环境中。可用 `VOICE_PORT` 配置端口、`MINIMAX_TTS_MODEL` 配置模型、`MINIMAX_VOICE_ID` 配置音色，默认使用 `speech-2.8-turbo` 和 `audiobook_male_1`。服务监听局域网地址时，设置 `VOICE_HOST` 并同时设置独立的 `VOICE_SERVER_TOKEN`。调用时在 Authorization 头中使用这个服务令牌。

| 路由 | 输入 | 输出 |
| --- | --- | --- |
| `GET /health` | 无 | 进程健康状态，独立于 MiniMax 凭据和配额 |
| `POST /v1/transcribe` | 原始音频字节，声明 MIME，可带 `X-Speech-Language: zh` | JSON 中的 `text` 和可选 `duration`，时长单位为秒 |
| `POST /v1/speech` | JSON 对象 `{"text":"你好"}` | `audio/mpeg` 音频流 |

```sh
curl --fail-with-body http://127.0.0.1:8788/health
curl --fail-with-body http://127.0.0.1:8788/v1/transcribe \
  -H 'Content-Type: audio/mp4' --data-binary @recording.m4a
curl --fail-with-body http://127.0.0.1:8788/v1/speech \
  -H 'Content-Type: application/json' --data '{"text":"你好，这是一条语音测试。"}' \
  --output reply.mp3
npm test
```

合成由服务内部创建 MiniMax 异步任务，每秒查询一次，完成后下载音频。若上游返回 TAR，服务在内存中提取 MP3。服务总请求时限为 90 秒，超时返回 504。断开请求后停止本地查询。已经提交的上游任务可能仍完成并计费，调用端应避免自动重发。服务进程不保存录音、文本或输出音频。

现在可以独立调用语音服务。Android 客户端仍遵循项目现有的 Gateway 入口约束，接入时通过 Gateway 将请求转发到语音服务。

[MiniMax 语音识别](https://platform.minimax.cn/docs/guides/speech-to-text) · [MiniMax 异步合成](https://platform.minimax.cn/docs/guides/speech-t2a-async)

## Android 的 Gateway 转发契约

待机页通过已登录的 Gateway 调用下列接口。Gateway 验证 Android 的会话令牌后，将同一路径和请求体转发给此服务，替换为服务间鉴权头。网关转发超时需覆盖语音服务的 90 秒时限。

| Gateway 路径 | JSON 请求 | JSON 响应 |
| --- | --- | --- |
| `POST /api/voice/transcribe` | `data_url`，带音频 MIME 和 Base64 的录音 | `text` |
| `POST /api/voice/speech` | `text` | `audio_base64`，MP3 的 Base64 |

客户端短回复使用 MiniMax 同步合成，超过 1000 字符时使用异步合成。Android 的聊天会话、连接地址和鉴权方式沿用原 Gateway。语音服务的 MiniMax Key 和服务间令牌不随 Android 发包。

## 服务端唤醒

启动独立的关键词检测进程，并通过现有 Gateway 的 `POST /api/voice/wake` 接入。检测进程监听本机 18789。准备 [sherpa-onnx 中英模型](https://k2-fsa.github.io/sherpa/onnx/kws/pretrained_models/index.html)，将解压后的模型目录与 `keywords.txt` 放到同一素材目录中。`keywords.txt` 内容为 `n ǐ h ǎo t iān t iān @你好天天`。

```sh
NANOBOT_WAKE_ASSETS=/path/to/kws-assets python voice-server/wake-detector.py --port 18789
```

Python 环境需安装 `sherpa-onnx`。在 Android 待机页开启唤醒后，前台检测到发声才把短音频窗口交给本机关键词检测。命中后继续使用同一条麦克风流，词后的部分保留用于命令转写。检测到发声后连续约 1.1 秒静音即提交，唤醒后约 8 秒无发声则回到待机。
