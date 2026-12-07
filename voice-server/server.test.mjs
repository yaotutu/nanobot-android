import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createVoiceServer } from './server.mjs';

async function start(t, fetchUpstream, settings = {}) {
  const server = createVoiceServer({ apiKey: 'fake-upstream-key', token: 'fake-local-token', fetchUpstream, pollMs: 1, ...settings });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(() => server.close());
  return (route, options) => fetch('http://127.0.0.1:' + server.address().port + route, options);
}

test('转写上传 multipart，业务错误也按失败返回', async (t) => {
  let calls = 0;
  const request = await start(t, async (url, options) => {
    calls++;
    assert.equal(new URL(url).pathname, '/v1/speech_to_text');
    assert.equal(options.headers.authorization, 'Bearer fake-upstream-key');
    assert.equal(options.headers.language, 'zh');
    assert.equal(options.body.get('model'), 'asr-1.0');
    assert.equal(options.body.get('file').name, 'recording.m4a');
    return Response.json(calls === 1 ? { text: '测试文本', duration: 2 } : { base_resp: { status_code: 1004 } });
  });
  const options = {
    method: 'POST', body: new Uint8Array([1, 2, 3]),
    headers: { authorization: 'Bearer fake-local-token', 'content-type': 'audio/mp4', 'x-speech-language': 'zh' },
  };
  const ok = await request('/v1/transcribe', options);
  assert.equal(ok.status, 200);
  assert.deepEqual(await ok.json(), { text: '测试文本', duration: 2 });
  assert.equal((await request('/v1/transcribe', options)).status, 502);
});

test('异步合成只创建一次任务，处理完成后返回音频流', async (t) => {
  const requests = [];
  let polled = false;
  const request = await start(t, async (url, options) => {
    const { pathname, search } = new URL(url);
    requests.push(pathname);
    if (pathname === '/v1/t2a_async_v2') {
      assert.equal(JSON.parse(options.body).text, '你好');
      // 模拟 int64 ID，查询时必须保留精确值。
      return new Response('{"task_id":9223372036854775807}');
    }
    if (pathname === '/v1/query/t2a_async_query_v2') {
      assert.equal(search, '?task_id=9223372036854775807');
      if (!polled) {
        polled = true;
        return Response.json({ status: 'Processing' });
      }
      return Response.json({ status: 'Success', file_id: 456 });
    }
    assert.equal(search, '?file_id=456');
    return new Response(new Uint8Array([73, 68, 51]), { headers: { 'content-type': 'application/octet-stream' } });
  });
  const result = await request('/v1/speech', {
    method: 'POST', body: '{"text":"你好"}',
    headers: { authorization: 'Bearer fake-local-token', 'content-type': 'application/json' },
  });
  assert.equal(result.headers.get('content-type'), 'audio/mpeg');
  assert.deepEqual([...new Uint8Array(await result.arrayBuffer())], [73, 68, 51]);
  assert.deepEqual(requests, [
    '/v1/t2a_async_v2', '/v1/query/t2a_async_query_v2', '/v1/query/t2a_async_query_v2', '/v1/files/retrieve_content',
  ]);
});

test('鉴权失败或无效输入不访问上游', async (t) => {
  const request = await start(t, () => assert.fail('不应请求上游'));
  assert.equal((await request('/health')).status, 200);
  assert.equal((await request('/v1/speech', { method: 'POST' })).status, 401);
  const headers = { authorization: 'Bearer fake-local-token', 'content-type': 'application/json' };
  assert.equal((await request('/v1/speech', { method: 'POST', headers, body: 'bad JSON' })).status, 400);
  assert.equal((await request('/v1/transcribe', { method: 'POST', headers })).status, 415);
});

test('合成超时停止轮询且不重复创建任务', async (t) => {
  let created = 0;
  const request = await start(t, async (url) => {
    if (url.endsWith('/t2a_async_v2')) {
      created++;
      return Response.json({ task_id: 1 });
    }
    return Response.json({ status: 'Processing' });
  }, { requestMs: 35 });
  const response = await request('/v1/speech', {
    method: 'POST', body: '{"text":"你好"}',
    headers: { authorization: 'Bearer fake-local-token', 'content-type': 'application/json' },
  });
  assert.equal(response.status, 504);
  assert.equal(created, 1);
});

test('从实际下载格式 TAR 中取出 MP3', async (t) => {
  const archive = Buffer.alloc(2048);
  archive.write('content-test.mp3', 0);
  archive.write('00000000003', 124);
  archive.write('0', 156);
  archive.write('ID3', 512);
  const request = await start(t, async (url) => {
    if (url.endsWith('/t2a_async_v2')) return Response.json({ task_id: 1 });
    if (url.includes('/query/')) return Response.json({ status: 'Success', file_id: 2 });
    return new Response(archive, { headers: { 'content-type': 'application/x-tar' } });
  });
  const response = await request('/v1/speech', {
    method: 'POST', body: '{"text":"你好"}',
    headers: { authorization: 'Bearer fake-local-token', 'content-type': 'application/json' },
  });
  assert.equal(response.headers.get('content-type'), 'audio/mpeg');
  assert.equal(await response.text(), 'ID3');
});

test('Gateway 桥接使用与 Android 一致的 JSON 输入和输出', async (t) => {
  const request = await start(t, async (url, options) => {
    if (url.endsWith('/speech_to_text')) {
      assert.equal(options.body.get('file').type, 'audio/mp4');
      assert.deepEqual([...new Uint8Array(await options.body.get('file').arrayBuffer())], [1, 2, 3]);
      return Response.json({ text: '识别结果', duration: 1 });
    }
    assert.ok(url.endsWith('/t2a_v2'));
    assert.equal(JSON.parse(options.body).stream, false);
    return Response.json({ data: { audio: '494433' } });
  });
  const post = (route, body) => request(route, {
    method: 'POST', body: JSON.stringify(body),
    headers: { authorization: 'Bearer fake-local-token', 'content-type': 'application/json' },
  });
  const transcript = await post('/api/voice/transcribe', { data_url: 'data:audio/mp4;base64,AQID' });
  assert.deepEqual(await transcript.json(), { text: '识别结果' });
  const audio = await post('/api/voice/speech', { text: '同一会话的回答' });
  assert.deepEqual(await audio.json(), { audio_base64: 'SUQz' });
  assert.equal((await post('/api/voice/transcribe', { data_url: 'data:text/html;base64,AQID' })).status, 400);
});
