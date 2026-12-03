#!/usr/bin/env node

import os from 'node:os';
import { performance } from 'node:perf_hooks';

const DEFAULT_WS_URL = 'ws://127.0.0.1:9101/ws/bulletScreen';
const DEFAULT_BASE_URL = 'http://127.0.0.1:8101/api';
const DEFAULT_VIDEO_ID = '200001';
const DEFAULT_CONNECTIONS = 500;
const DEFAULT_RATE = 100;
const DEFAULT_DURATION_SEC = 10;
const DEFAULT_SENDERS = 20;
const DEFAULT_CONNECT_CONCURRENCY = 50;
const DEFAULT_DRAIN_MS = 1500;
const MAX_HISTOGRAM_MS = 5000;
const CONNECT_TIMEOUT_MS = 10000;

function parseArgs(argv) {
  const opts = {
    wsUrl: DEFAULT_WS_URL,
    baseUrl: DEFAULT_BASE_URL,
    videoId: DEFAULT_VIDEO_ID,
    connections: DEFAULT_CONNECTIONS,
    rate: DEFAULT_RATE,
    duration: DEFAULT_DURATION_SEC,
    senders: DEFAULT_SENDERS,
    connectConcurrency: DEFAULT_CONNECT_CONCURRENCY,
    drainMs: DEFAULT_DRAIN_MS,
    strict: false,
  };

  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (arg === '--help' || arg === '-h') {
      opts.help = true;
      continue;
    }
    if (arg === '--strict') {
      opts.strict = true;
      continue;
    }
    if (!arg.startsWith('--')) {
      throw new Error(`未知参数: ${arg}`);
    }
    const key = arg.slice(2);
    const val = argv[i + 1];
    if (val === undefined || val.startsWith('--')) {
      throw new Error(`参数 --${key} 缺少值`);
    }
    i += 1;

    switch (key) {
      case 'ws-url':
        opts.wsUrl = val.replace(/\/+$/, '');
        break;
      case 'base-url':
        opts.baseUrl = val.replace(/\/+$/, '');
        break;
      case 'video-id':
        if (!/^[1-9][0-9]{0,18}$/.test(val)) {
          throw new Error(`--video-id 必须为正整数，当前值: ${val}`);
        }
        opts.videoId = val;
        break;
      case 'connections':
        opts.connections = parsePositiveInt(val, '--connections');
        break;
      case 'rate':
        opts.rate = parsePositiveInt(val, '--rate');
        break;
      case 'duration':
        opts.duration = parsePositiveInt(val, '--duration');
        break;
      case 'senders':
        opts.senders = parsePositiveInt(val, '--senders');
        break;
      case 'connect-concurrency':
        opts.connectConcurrency = parsePositiveInt(val, '--connect-concurrency');
        break;
      case 'drain-ms':
        opts.drainMs = parseNonNegativeInt(val, '--drain-ms');
        break;
      case 'token':
        opts.token = val.trim();
        break;
      case 'account':
        opts.account = val;
        break;
      case 'password':
        opts.password = val;
        break;
      default:
        throw new Error(`不支持的参数: --${key}`);
    }
  }
  return opts;
}

function parsePositiveInt(raw, flagName) {
  const num = Number(raw);
  if (!Number.isInteger(num) || num < 1) {
    throw new Error(`${flagName} 必须为正整数，当前值: ${raw}`);
  }
  return num;
}

function parseNonNegativeInt(raw, flagName) {
  const num = Number(raw);
  if (!Number.isInteger(num) || num < 0) {
    throw new Error(`${flagName} 必须为非负整数，当前值: ${raw}`);
  }
  return num;
}

function printUsage() {
  console.log(`用法:
  node scripts/danmaku-loadtest.mjs (--token <jwt> | --account <账号> --password <密码>) [选项]

选项:
  --ws-url <url>               WebSocket 网关前缀 (默认: ${DEFAULT_WS_URL})
  --video-id <id>              压测房间 videoId (默认: ${DEFAULT_VIDEO_ID})
  --connections <N>            并发连接数 (默认: ${DEFAULT_CONNECTIONS})
  --rate <N>                   每秒发送弹幕数 (默认: ${DEFAULT_RATE})
  --duration <N>               持续发送秒数 (默认: ${DEFAULT_DURATION_SEC})
  --senders <N>                轮询发送的连接数 (默认: ${DEFAULT_SENDERS})
  --connect-concurrency <N>    建连并发批次大小 (默认: ${DEFAULT_CONNECT_CONCURRENCY})
  --drain-ms <N>               发送结束后等待合批刷出毫秒数 (默认: ${DEFAULT_DRAIN_MS})
  --base-url <url>             HTTP API 根地址 (用于账号密码登录, 默认: ${DEFAULT_BASE_URL})
  --strict                     任一连接失败、泄露 token 或投递率 < 99% 时返回非零退出码`);
}

function normalizeAuthorization(rawToken) {
  if (!rawToken) {
    throw new Error('缺少认证凭据，请提供 --token 或 --account/--password');
  }
  if (/^Bearer\s+/i.test(rawToken)) {
    return rawToken;
  }
  return `Bearer ${rawToken}`;
}

async function resolveAuthorization(opts) {
  if (opts.token) {
    return normalizeAuthorization(opts.token);
  }
  if (opts.account && opts.password) {
    const response = await fetch(`${opts.baseUrl}/user/loginPassword`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ account: opts.account, password: opts.password }),
    });
    const payload = await response.json();
    if (!response.ok || !payload || payload.code !== 0 || !payload.data?.token) {
      throw new Error(`登录失败: HTTP ${response.status} ${payload?.message || ''}`);
    }
    return normalizeAuthorization(payload.data.token);
  }
  throw new Error('必须提供 --token，或同时提供 --account 与 --password');
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function formatBytesMb(bytes) {
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function percentileFromHistogram(histogram, overflowCount, maxMs, totalCount, percentile) {
  if (totalCount === 0) {
    return 0;
  }
  const targetRank = Math.ceil((percentile / 100) * totalCount);
  let cumulative = 0;
  for (let ms = 0; ms <= MAX_HISTOGRAM_MS; ms += 1) {
    cumulative += histogram[ms];
    if (cumulative >= targetRank) {
      return ms;
    }
  }
  return overflowCount > 0 ? maxMs : MAX_HISTOGRAM_MS;
}

function createStats(rawSecretToken) {
  const histogram = new Uint32Array(MAX_HISTOGRAM_MS + 1);
  return {
    rawSecretToken,
    histogram,
    overflowCount: 0,
    latencySamples: 0,
    latencySumMs: 0,
    latencyMinMs: Number.POSITIVE_INFINITY,
    latencyMaxMs: 0,
    connectedCount: 0,
    connectFailedCount: 0,
    closedDuringTest: 0,
    onlineCountFrames: 0,
    lastOnlineCount: 0,
    batchFramesReceived: 0,
    deliveredItemsTotal: 0,
    errorFramesReceived: 0,
    authExpiredFramesReceived: 0,
    tokenLeakCount: 0,
    parseFailureCount: 0,
    totalSent: 0,
    sendErrors: 0,
  };
}

function recordLatency(stats, latencyMs) {
  const clamped = Math.max(0, Math.round(latencyMs));
  stats.latencySamples += 1;
  stats.latencySumMs += clamped;
  if (clamped < stats.latencyMinMs) {
    stats.latencyMinMs = clamped;
  }
  if (clamped > stats.latencyMaxMs) {
    stats.latencyMaxMs = clamped;
  }
  if (clamped <= MAX_HISTOGRAM_MS) {
    stats.histogram[clamped] += 1;
  } else {
    stats.overflowCount += 1;
  }
}

function handleServerMessage(stats, rawData, isStopping) {
  const text = typeof rawData === 'string' ? rawData : String(rawData);
  if (
    text.includes('"authorization"') ||
    (stats.rawSecretToken && text.includes(stats.rawSecretToken))
  ) {
    stats.tokenLeakCount += 1;
  }

  let frame;
  try {
    frame = JSON.parse(text);
  } catch {
    stats.parseFailureCount += 1;
    return;
  }
  if (!frame || typeof frame.type !== 'number') {
    return;
  }

  switch (frame.type) {
    case 1:
      stats.onlineCountFrames += 1;
      if (typeof frame.data === 'number') {
        stats.lastOnlineCount = frame.data;
      }
      break;
    case 2: {
      if (Array.isArray(frame.data)) {
        stats.batchFramesReceived += 1;
        stats.deliveredItemsTotal += frame.data.length;
        const nowEpochMs = Date.now();
        for (const item of frame.data) {
          if (item && typeof item.text === 'string' && item.text.startsWith('lt|')) {
            const parts = item.text.split('|');
            if (parts.length >= 3) {
              const sentAt = Number(parts[2]);
              if (Number.isFinite(sentAt)) {
                recordLatency(stats, nowEpochMs - sentAt);
              }
            }
          }
        }
      }
      break;
    }
    case 400:
      stats.errorFramesReceived += 1;
      break;
    case 401:
      stats.authExpiredFramesReceived += 1;
      break;
    default:
      break;
  }

  if (isStopping()) {
    // 保留占位便于未来区分停机期统计
  }
}

function openConnection(url, stats, isStopping) {
  return new Promise((resolve) => {
    const ws = new WebSocket(url);
    let settled = false;

    const timer = setTimeout(() => {
      if (!settled) {
        settled = true;
        stats.connectFailedCount += 1;
        try {
          ws.close();
        } catch {
          // ignore
        }
        resolve(null);
      }
    }, CONNECT_TIMEOUT_MS);

    ws.addEventListener('open', () => {
      if (!settled) {
        settled = true;
        clearTimeout(timer);
        stats.connectedCount += 1;
        resolve(ws);
      }
    });

    ws.addEventListener('message', (event) => {
      handleServerMessage(stats, event.data, isStopping);
    });

    ws.addEventListener('close', () => {
      if (!settled) {
        settled = true;
        clearTimeout(timer);
        stats.connectFailedCount += 1;
        resolve(null);
      } else if (!isStopping()) {
        stats.closedDuringTest += 1;
      }
    });

    ws.addEventListener('error', () => {
      if (!settled) {
        settled = true;
        clearTimeout(timer);
        stats.connectFailedCount += 1;
        resolve(null);
      }
    });
  });
}

async function connectPool(wsTargetUrl, totalConnections, batchSize, stats, isStopping) {
  const openSockets = [];
  for (let offset = 0; offset < totalConnections; offset += batchSize) {
    const end = Math.min(offset + batchSize, totalConnections);
    const promises = [];
    for (let i = offset; i < end; i += 1) {
      promises.push(openConnection(wsTargetUrl, stats, isStopping));
    }
    const results = await Promise.all(promises);
    for (const ws of results) {
      if (ws && ws.readyState === WebSocket.OPEN) {
        openSockets.push(ws);
      }
    }
  }
  return openSockets;
}

async function runSendSchedule(sockets, authorization, opts, stats) {
  const totalTargetMessages = opts.rate * opts.duration;
  const senderCount = Math.min(opts.senders, sockets.length);
  if (senderCount === 0) {
    throw new Error('没有可用的已连接 WebSocket 发送通道');
  }

  const intervalMs = 1000 / opts.rate;
  const startPerfMs = performance.now();
  let seq = 0;

  while (seq < totalTargetMessages) {
    const nowPerfMs = performance.now();
    const targetPerfMs = startPerfMs + seq * intervalMs;
    const waitMs = targetPerfMs - nowPerfMs;

    if (waitMs > 2) {
      await sleep(Math.min(waitMs - 1, 20));
      continue;
    }

    // 追赶当前时间片内应发消息，防止定时器轻微漂移掉速
    const dueLimit = Math.min(totalTargetMessages, Math.floor((nowPerfMs - startPerfMs) / intervalMs) + 1);
    while (seq < dueLimit) {
      const ws = sockets[seq % senderCount];
      if (ws && ws.readyState === WebSocket.OPEN) {
        const frame = JSON.stringify({
          authorization,
          videoId: opts.videoId,
          content: `lt|${seq}|${Date.now()}|负载测试弹幕`,
          playbackTime: Number(((seq % 600) * 0.5).toFixed(2)),
          color: '#FFFFFF',
        });
        try {
          ws.send(frame);
          stats.totalSent += 1;
        } catch {
          stats.sendErrors += 1;
        }
      } else {
        stats.sendErrors += 1;
      }
      seq += 1;
    }
  }
}

async function closeAllSockets(sockets) {
  const closePromises = sockets.map((ws) => {
    if (!ws || ws.readyState === WebSocket.CLOSED) {
      return Promise.resolve();
    }
    return new Promise((resolve) => {
      const timeout = setTimeout(resolve, 1000);
      ws.addEventListener(
        'close',
        () => {
          clearTimeout(timeout);
          resolve();
        },
        { once: true }
      );
      try {
        if (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING) {
          ws.close(1000, 'loadtest complete');
        } else {
          clearTimeout(timeout);
          resolve();
        }
      } catch {
        clearTimeout(timeout);
        resolve();
      }
    });
  });
  await Promise.all(closePromises);
}

async function main() {
  if (typeof WebSocket !== 'function') {
    throw new Error(`当前 Node 版本 (${process.version}) 不支持全局 WebSocket，请升级至 Node >= 22`);
  }

  const opts = parseArgs(process.argv.slice(2));
  if (opts.help) {
    printUsage();
    return;
  }

  const authorization = await resolveAuthorization(opts);
  const rawSecretToken = authorization.replace(/^Bearer\s+/i, '');
  const wsTargetUrl = `${opts.wsUrl}/${opts.videoId}`;
  const stats = createStats(rawSecretToken);

  let stopping = false;
  const isStopping = () => stopping;

  const startMem = process.memoryUsage();
  let peakRssBytes = startMem.rss;
  let peakHeapBytes = startMem.heapUsed;
  const memSampler = setInterval(() => {
    const current = process.memoryUsage();
    if (current.rss > peakRssBytes) {
      peakRssBytes = current.rss;
    }
    if (current.heapUsed > peakHeapBytes) {
      peakHeapBytes = current.heapUsed;
    }
  }, 200);

  console.log(`开始建立连接: target=${wsTargetUrl}, connections=${opts.connections}, rate=${opts.rate} msg/s, duration=${opts.duration}s`);
  const connectStartMs = performance.now();
  const sockets = await connectPool(
    wsTargetUrl,
    opts.connections,
    opts.connectConcurrency,
    stats,
    isStopping
  );
  const connectElapsedMs = performance.now() - connectStartMs;
  console.log(`建连完成: 成功=${stats.connectedCount}, 失败=${stats.connectFailedCount}, 耗时=${connectElapsedMs.toFixed(1)}ms`);

  if (sockets.length === 0) {
    clearInterval(memSampler);
    throw new Error('所有 WebSocket 连接均建立失败');
  }

  // 等待首轮在线人数稳定后再开始计时发送
  await sleep(200);

  const sendCpuStart = process.cpuUsage();
  const sendWallStartMs = performance.now();
  await runSendSchedule(sockets, authorization, opts, stats);
  const sendWallElapsedMs = performance.now() - sendWallStartMs;

  if (opts.drainMs > 0) {
    await sleep(opts.drainMs);
  }
  stopping = true;

  const totalCpuUsage = process.cpuUsage(sendCpuStart);
  const totalMeasuredWallMs = performance.now() - sendWallStartMs;
  clearInterval(memSampler);

  const endMem = process.memoryUsage();
  await closeAllSockets(sockets);

  const expectedDeliveries = stats.totalSent * stats.connectedCount;
  const deliveryRatio = expectedDeliveries > 0
    ? (stats.deliveredItemsTotal / expectedDeliveries) * 100
    : 0;
  const avgLatencyMs = stats.latencySamples > 0 ? stats.latencySumMs / stats.latencySamples : 0;
  const minLatencyMs = stats.latencySamples > 0 ? stats.latencyMinMs : 0;
  const p50LatencyMs = percentileFromHistogram(
    stats.histogram,
    stats.overflowCount,
    stats.latencyMaxMs,
    stats.latencySamples,
    50
  );
  const p95LatencyMs = percentileFromHistogram(
    stats.histogram,
    stats.overflowCount,
    stats.latencyMaxMs,
    stats.latencySamples,
    95
  );
  const p99LatencyMs = percentileFromHistogram(
    stats.histogram,
    stats.overflowCount,
    stats.latencyMaxMs,
    stats.latencySamples,
    99
  );

  const cpuTimeMs = (totalCpuUsage.user + totalCpuUsage.system) / 1000;
  const cpuUtilizationSingleCorePct = totalMeasuredWallMs > 0 ? (cpuTimeMs / totalMeasuredWallMs) * 100 : 0;
  const cpuUtilizationAllCoresPct = cpuUtilizationSingleCorePct / Math.max(1, os.cpus().length);
  const actualRate = sendWallElapsedMs > 0 ? (stats.totalSent * 1000) / sendWallElapsedMs : 0;
  const avgOnlinePerConn = stats.connectedCount > 0 ? stats.onlineCountFrames / stats.connectedCount : 0;

  console.log('\n================ 弹幕网关压测报告 (Client Side) ================');
  console.log(`目标地址             : ${wsTargetUrl}`);
  console.log(`并发连接             : 成功 ${stats.connectedCount} / 失败 ${stats.connectFailedCount} (建连 ${connectElapsedMs.toFixed(1)} ms)`);
  console.log(`压测发送             : 发送 ${stats.totalSent} 条 / 失败 ${stats.sendErrors} 条 / 实际速率 ${actualRate.toFixed(1)} msg/s`);
  console.log(`广播投递             : 预期 ${expectedDeliveries} 条次 / 实收 ${stats.deliveredItemsTotal} 条次 (${deliveryRatio.toFixed(2)}%)`);
  console.log(`合批广播帧           : 共收 ${stats.batchFramesReceived} 帧 (平均 ${(stats.deliveredItemsTotal / Math.max(1, stats.batchFramesReceived)).toFixed(2)} 条/帧)`);
  console.log(`在线人数帧(type=1)   : 共 ${stats.onlineCountFrames} 帧 (平均 ${avgOnlinePerConn.toFixed(2)} 帧/连接, 末次人数 ${stats.lastOnlineCount})`);
  console.log(`协议错误/鉴权/泄露   : 400=${stats.errorFramesReceived}, 401=${stats.authExpiredFramesReceived}, tokenLeak=${stats.tokenLeakCount}, unexpectedClose=${stats.closedDuringTest}`);
  console.log(`端到端延迟 (ms)      : min=${minLatencyMs}, avg=${avgLatencyMs.toFixed(2)}, p50=${p50LatencyMs}, p95=${p95LatencyMs}, p99=${p99LatencyMs}, max=${stats.latencyMaxMs}`);
  console.log(`客户端进程 CPU       : 耗时 ${cpuTimeMs.toFixed(1)} ms (单核等效 ${cpuUtilizationSingleCorePct.toFixed(1)}%, 整机 ${cpuUtilizationAllCoresPct.toFixed(1)}% / ${os.cpus().length} cores)`);
  console.log(`客户端进程内存       : RSS start=${formatBytesMb(startMem.rss)} peak=${formatBytesMb(peakRssBytes)} end=${formatBytesMb(endMem.rss)}, Heap peak=${formatBytesMb(peakHeapBytes)}`);
  console.log('==================================================================');

  if (opts.strict) {
    const failures = [];
    if (stats.connectFailedCount > 0) failures.push(`connectFailedCount=${stats.connectFailedCount}`);
    if (stats.sendErrors > 0) failures.push(`sendErrors=${stats.sendErrors}`);
    if (stats.tokenLeakCount > 0) failures.push(`tokenLeakCount=${stats.tokenLeakCount}`);
    if (stats.authExpiredFramesReceived > 0) failures.push(`authExpiredFrames=${stats.authExpiredFramesReceived}`);
    if (stats.errorFramesReceived > 0) failures.push(`errorFrames=${stats.errorFramesReceived}`);
    if (deliveryRatio < 99.0) failures.push(`deliveryRatio=${deliveryRatio.toFixed(2)}% < 99%`);
    if (failures.length > 0) {
      throw new Error(`严格压测校验未通过: ${failures.join(', ')}`);
    }
  }
}

main().catch((err) => {
  console.error('压测执行失败:', err.message);
  process.exit(1);
});
