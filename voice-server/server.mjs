import { createServer } from 'node:http';
import { timingSafeEqual } from 'node:crypto';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { setTimeout as delay } from 'node:timers/promises';
import { realpathSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

const upstream = 'https://api.minimax.cn/v1/';
const formats = new Map(Object.entries({
  'audio/wav': 'wav', 'audio/x-wav': 'wav', 'audio/mpeg': 'mp3',
  'audio/mp4': 'm4a', 'audio/m4a': 'm4a', 'audio/x-m4a': 'm4a',
  'audio/aac': 'aac', 'audio/flac': 'flac', 'audio/ogg': 'ogg',
  'audio/opus': 'opus', 'audio/aiff': 'aiff', 'audio/x-aiff': 'aiff',
}));

class RequestError extends Error {
  constructor(status, code) {
    super(code);
    this.status = status;
  }
}

function json(res, status, payload) {
  res.writeHead(status, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
  res.end(JSON.stringify(payload));
}

async function readBody(req, maxBytes) {
  // 超出限制时仍能返回完整的 413，响应发出后由 HTTP 连接关闭来停止继续接收。
  if (Number(req.headers['content-length']) > maxBytes) {
    throw new RequestError(413, 'body_too_large');
  }
  const chunks = [];
  let length = 0;
  for await (const chunk of req.iterator({ destroyOnReturn: false })) {
    length += chunk.length;
    if (length > maxBytes) throw new RequestError(413, 'body_too_large');
    chunks.push(chunk);
  }
  return Buffer.concat(chunks, length);
}

function authorized(candidate, token) {
  if (!token) return true;
  const actual = Buffer.from(candidate ?? '');
  const expected = Buffer.from('Bearer ' + token);
  return actual.length === expected.length && timingSafeEqual(actual, expected);
}

function providerId(value) {
  // MiniMax 的任务和文件 ID 都是整数，校验后才用于构造请求。
  if ((typeof value === 'string' && /^\d+$/.test(value)) ||
      (Number.isSafeInteger(value) && value > 0)) return String(value);
  throw new RequestError(502, 'invalid_provider_id');
}

async function providerJson(response) {
  // MiniMax 使用 int64。保留任务及文件 ID 的 JSON 原始字面值，避免 JavaScript 数字舍入。
  const value = JSON.parse(await response.text(), (key, item, context) => {
    if ((key === 'task_id' || key === 'file_id') && typeof item === 'number') {
      return context.source;
    }
    return item;
  });
  if (value?.base_resp?.status_code && value.base_resp.status_code !== 0) {
    // 上游有 HTTP 200 携带业务错误的情况。不要把可能含请求内容的上游正文发给调用方。
    throw new RequestError(502, 'provider_rejected:' + Number(value.base_resp.status_code));
  }
  return value;
}

function sendGatewayAudio(res, mp3) {
  if (mp3.length === 0 || mp3.length > 8_000_000) throw new RequestError(502, 'provider_audio_size');
  return json(res, 200, { audio_base64: mp3.toString('base64') });
}

async function readDownload(body, limit) {
  const chunks = [];
  let length = 0;
  for await (const chunk of body) {
    length += chunk.length;
    if (length > limit) throw new RequestError(502, 'provider_audio_size');
    chunks.push(chunk);
  }
  return Buffer.concat(chunks, length);
}

async function unpackMp3(body) {
  // MiniMax 的异步接口可能返回 TAR。只读取内存中的普通 MP3 条目，不执行任何磁盘解包。
  const archive = await readDownload(body, 32_000_000);
  for (let offset = 0; offset + 512 <= archive.length;) {
    if (archive[offset] === 0) break;
    const name = archive.toString('utf8', offset, offset + 100).split('\0')[0];
    const sizeField = archive.toString('ascii', offset + 124, offset + 136).split('\0')[0].trim();
    if (!/^[0-7]+$/.test(sizeField)) break;
    const size = Number.parseInt(sizeField, 8);
    const start = offset + 512;
    if (size > archive.length - start) break;
    const type = archive[offset + 156];
    if ((type === 0 || type === 48) && size > 0 && /\.mp3$/i.test(name)) {
      return archive.subarray(start, start + size);
    }
    offset = start + Math.ceil(size / 512) * 512;
  }
  throw new RequestError(502, 'provider_archive_missing_mp3');
}

export function createVoiceServer({
  apiKey, token, voiceId = 'audiobook_male_1', model = 'speech-2.8-turbo',
  fetchUpstream = fetch, pollMs = 1000, requestMs = 90_000,
}) {
  if (!apiKey?.trim()) throw new Error('请先设置 MINIMAX_API_KEY');

  return createServer(async (req, res) => {
    const path = req.url?.split('?')[0];
    if (req.method === 'GET' && path === '/health') return json(res, 200, { status: 'ok' });
    const gatewayRoute = path === '/api/voice/transcribe' || path === '/api/voice/speech';
    const transcribe = path === '/v1/transcribe' || path === '/api/voice/transcribe';
    if (req.method !== 'POST' || (!gatewayRoute && !transcribe && path !== '/v1/speech')) {
      return json(res, 404, { error: 'not_found' });
    }
    if (!authorized(req.headers.authorization, token)) return json(res, 401, { error: 'unauthorized' });

    const client = new AbortController();
    const deadline = AbortSignal.timeout(requestMs);
    const signal = AbortSignal.any([client.signal, deadline]);
    res.once('close', () => {
      // 客户端取消时停止本地轮询和下载。已经创建的上游任务可能继续运行。
      if (!res.writableFinished) client.abort();
    });

    async function call(route, options = {}) {
      const response = await fetchUpstream(upstream + route, {
        ...options,
        signal,
        headers: { authorization: 'Bearer ' + apiKey, ...options.headers },
      });
      if (!response.ok) {
        await response.body?.cancel();
        throw new RequestError(response.status === 429 ? 429 : 502, 'provider_http:' + response.status);
      }
      return response;
    }

    const contentType = (req.headers['content-type'] ?? '').split(';')[0].trim().toLowerCase();
    try {
      if (transcribe) {
        let mime = contentType;
        let bytes;
        if (gatewayRoute) {
          if (contentType !== 'application/json') throw new RequestError(415, 'expected_json');
          let recording;
          const body = await readBody(req, 8_000_000);
          try { recording = JSON.parse(body); } catch { throw new RequestError(400, 'invalid_json'); }
          // Android 录音已经封装为 data URL。只接受带受支持音频 MIME 的 Base64。
          const match = typeof recording?.data_url === 'string' &&
            /^data:(audio\/[a-z0-9.-]+);base64,([A-Za-z0-9+/]+={0,2})$/i.exec(recording.data_url);
          if (!match || match[2].length % 4 !== 0) throw new RequestError(400, 'invalid_audio_data_url');
          mime = match[1].toLowerCase();
          bytes = Buffer.from(match[2], 'base64');
        }
        const format = formats.get(mime);
        if (!format) throw new RequestError(415, 'unsupported_audio_type');
        bytes ??= await readBody(req, 50_000_000);
        if (bytes.length === 0) throw new RequestError(400, 'empty_audio');
        const form = new FormData();
        form.set('model', 'asr-1.0');
        form.set('file', new Blob([bytes], { type: mime }), 'recording.' + format);
        const language = req.headers['x-speech-language'];
        if (language && !/^[a-z]{2,3}(?:-[a-z0-9]{2,8})*$/i.test(language)) {
          throw new RequestError(400, 'invalid_language');
        }
        const result = await providerJson(await call('speech_to_text', {
          method: 'POST', body: form, headers: language ? { language } : {},
        }));
        if (typeof result?.text !== 'string') throw new RequestError(502, 'invalid_transcription');
        return json(res, 200, gatewayRoute ? { text: result.text } : { text: result.text, duration: result.duration });
      }

      if (contentType !== 'application/json') throw new RequestError(415, 'expected_json');
      let payload;
      const body = await readBody(req, 640_000);
      try { payload = JSON.parse(body); } catch { throw new RequestError(400, 'invalid_json'); }
      const input = typeof payload?.text === 'string' ? payload.text.trim() : '';
      // 按每个 Unicode 字符最多两个计费字符保守约束，兼容中文及混合文本的上游输入上限。
      if (!input || Array.from(input).length > 50_000) throw new RequestError(400, 'invalid_text');
      // 日常短答直接合成，避免异步任务排队阻塞对话。独立 API 和长文本仍用异步接口。
      if (gatewayRoute && Array.from(input).length <= 1000) {
        const result = await providerJson(await call('t2a_v2', {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({
            model, text: input, stream: false, output_format: 'hex', language_boost: 'auto',
            voice_setting: { voice_id: voiceId },
            audio_setting: { format: 'mp3' },
          }),
        }));
        const hex = result?.data?.audio;
        if (typeof hex !== 'string' || !hex || hex.length > 16_000_000 ||
            hex.length % 2 !== 0 || !/^[0-9a-f]+$/i.test(hex)) {
          throw new RequestError(502, 'invalid_provider_audio');
        }
        return sendGatewayAudio(res, Buffer.from(hex, 'hex'));
      }
      const task = await providerJson(await call('t2a_async_v2', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          model, text: input, language_boost: 'auto',
          voice_setting: { voice_id: voiceId },
          audio_setting: { format: 'mp3' },
        }),
      }));
      const id = providerId(task?.task_id);

      // 同一个请求只创建一次任务，避免超时或上游失败时重复生成和计费。
      while (true) {
        const state = await providerJson(await call('query/t2a_async_query_v2?task_id=' + id));
        const status = String(state?.status).toLowerCase();
        if (status === 'success') {
          const audio = await call('files/retrieve_content?file_id=' + providerId(state.file_id));
          const mime = audio.headers.get('content-type') ?? '';
          if (audio.body && /^application\/(?:x-)?tar(?:;|$)/i.test(mime)) {
            const mp3 = await unpackMp3(audio.body);
            if (gatewayRoute) return sendGatewayAudio(res, mp3);
            res.writeHead(200, {
              'content-type': 'audio/mpeg', 'cache-control': 'no-store', 'content-length': mp3.length,
            });
            res.end(mp3);
            return;
          }
          if (!audio.body || !/^(audio\/|application\/octet-stream)/i.test(mime)) {
            await audio.body?.cancel();
            throw new RequestError(502, 'invalid_provider_audio');
          }
          if (gatewayRoute) return sendGatewayAudio(res, await readDownload(audio.body, 8_000_000));
          res.writeHead(200, { 'content-type': 'audio/mpeg', 'cache-control': 'no-store' });
          await pipeline(Readable.fromWeb(audio.body), res, { signal });
          return;
        }
        if (status !== 'processing') throw new RequestError(502, 'synthesis_' + (
          ['failed', 'expired'].includes(status) ? status : 'invalid_status'
        ));
        await delay(pollMs, undefined, { signal });
      }
    } catch (error) {
      if (res.destroyed || client.signal.aborted) return;
      if (res.headersSent) return res.destroy();
      if (error instanceof RequestError && error.status === 413) res.setHeader('connection', 'close');
      if (deadline.aborted) return json(res, 504, { error: 'provider_timeout' });
      if (error instanceof RequestError) return json(res, error.status, { error: error.message });
      return json(res, 502, { error: 'provider_unavailable' });
    }
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href) {
  const host = process.env.VOICE_HOST || '127.0.0.1';
  const port = Number(process.env.VOICE_PORT || '8788');
  const token = process.env.VOICE_SERVER_TOKEN?.trim();
  if (!['127.0.0.1', '::1', 'localhost'].includes(host) && !token) {
    throw new Error('监听非本机地址时需设置 VOICE_SERVER_TOKEN');
  }
  const server = createVoiceServer({
    apiKey: process.env.MINIMAX_API_KEY?.trim(), token,
    model: process.env.MINIMAX_TTS_MODEL || undefined, voiceId: process.env.MINIMAX_VOICE_ID || undefined,
  });
  server.listen(port, host, () => console.log('Voice server listening on ' + host + ':' + server.address().port));
}
