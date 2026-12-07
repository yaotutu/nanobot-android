import argparse
import io
import json
import os
import statistics
import time
import wave
from array import array
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

import sherpa_onnx

ROOT = Path(os.environ.get("NANOBOT_WAKE_ASSETS", Path(__file__).resolve().parent))
MODEL = ROOT / "sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20"
CONFIG = "epoch-13-avg-2-chunk-8-left-64"
SAMPLE_RATE = 16000
CHUNK = SAMPLE_RATE // 10
MAX_LENGTH = 1_100_000


def build_spotter():
    return sherpa_onnx.KeywordSpotter(
        tokens=str(MODEL / "tokens.txt"),
        encoder=str(MODEL / f"encoder-{CONFIG}.int8.onnx"),
        decoder=str(MODEL / f"decoder-{CONFIG}.onnx"),
        joiner=str(MODEL / f"joiner-{CONFIG}.int8.onnx"),
        keywords_file=str(ROOT / "keywords.txt"),
        num_threads=1,
        provider="cpu",
    )


def detect(spotter, raw, realtime=False):
    with wave.open(io.BytesIO(raw), "rb") as wav:
        if (wav.getnchannels(), wav.getsampwidth(), wav.getframerate()) != (1, 2, SAMPLE_RATE):
            raise ValueError("需要 16 kHz、16-bit 单声道 WAV")
        pcm = array("h", wav.readframes(wav.getnframes()))
    stream = spotter.create_stream()
    started = time.perf_counter()
    samples = len(pcm)
    # 补一小段静音模拟人说完后的空白；事件报告使用整条流的音频时钟。
    pcm.extend([0] * (SAMPLE_RATE // 2))
    events = []
    block_times = []
    for i in range(0, len(pcm), CHUNK):
        block = pcm[i:i + CHUNK]
        if realtime:
            time.sleep(max(0, started + (i + len(block)) / SAMPLE_RATE - time.perf_counter()))
        step = time.perf_counter()
        stream.accept_waveform(SAMPLE_RATE, [sample / 32768 for sample in block])
        while spotter.is_ready(stream):
            spotter.decode_stream(stream)
            hit = spotter.get_result(stream)
            if hit:
                emitted = (i + len(block)) * 1000 // SAMPLE_RATE
                # 模型词元时间比发出事件更早。给最后一个音节留短尾，再保留后续指令音频。
                timestamps = spotter.timestamps(stream)
                end = min(emitted, int(timestamps[-1] * 1000) + 120) if timestamps else max(0, emitted - 240)
                events.append({"keyword": hit, "emitted_at_audio_ms": emitted, "end_ms": end})
                spotter.reset_stream(stream)
        block_times.append((time.perf_counter() - step) * 1000)
    return {
        "audio_ms": samples * 1000 // SAMPLE_RATE,
        "processed_ms": len(pcm) * 1000 // SAMPLE_RATE,
        "events": events,
        "inference_ms": round(sum(block_times), 2),
        "block_ms": block_times,
    }


def benchmark(spotter):
    rows = []
    for path in sorted((ROOT / "samples").glob("*.wav")):
        data = path.read_bytes()
        detect(spotter, data)
        trials = [detect(spotter, data) for _ in range(15)]
        blocks = sorted(block for trial in trials for block in trial["block_ms"])
        result = dict(trials[0])
        result.pop("block_ms")
        result.update(sample=path.stem, trials=len(trials), hits=sum(bool(t["events"]) for t in trials),
                      median_inference_ms=round(statistics.median(t["inference_ms"] for t in trials), 2),
                      block_p95_ms=round(blocks[int(len(blocks) * .95)], 2))
        rows.append(result)
    return rows


def serve(spotter, port):
    class Handler(BaseHTTPRequestHandler):
        def respond(self, value, status=200):
            data = json.dumps(value, ensure_ascii=False, indent=2).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            query = urlsplit(self.path)
            options = parse_qs(query.query)
            if query.path == "/":
                return self.respond({"model": "Zipformer zh-en 3M INT8", "threads": 1, "keyword": "你好天天",
                                     "examples": ["/demo?sample=yes", "/demo?sample=near", "/demo?sample=talk"],
                                     "upload": "POST /detect with WAV bytes"})
            name = options.get("sample", [""])[0]
            if query.path == "/demo" and name in {"yes", "near", "talk"}:
                value = detect(spotter, (ROOT / "samples" / f"{name}.wav").read_bytes(),
                               options.get("realtime") == ["1"])
                value.pop("block_ms")
                return self.respond(value)
            return self.respond({"error": "not_found"}, 404)

        def do_POST(self):
            if self.path != "/detect":
                return self.respond({"error": "not_found"}, 404)
            try:
                length = int(self.headers.get("Content-Length", 0))
                if not 0 < length <= MAX_LENGTH:
                    raise ValueError("音频文件需小于 1.1 MB")
                result = detect(spotter, self.rfile.read(length))
                result.pop("block_ms")
                return self.respond(result)
            except (ValueError, EOFError, wave.Error) as exc:
                return self.respond({"error": str(exc)}, 400)

    HTTPServer(("127.0.0.1", port), Handler).serve_forever()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int)
    args = parser.parse_args()
    spotter = build_spotter()
    if args.port:
        serve(spotter, args.port)
    else:
        print(json.dumps(benchmark(spotter), ensure_ascii=False, indent=2))
