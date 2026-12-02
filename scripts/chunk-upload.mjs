#!/usr/bin/env node

import { createHash } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { open, stat } from 'node:fs/promises';
import path from 'node:path';

const DEFAULT_BASE_URL = 'http://127.0.0.1:8101/api';
const DEFAULT_CONCURRENCY = 4;
const DEFAULT_BATCH_SIZE = 32;
const MAX_BATCH_SIZE = 32;

function parseArgs(argv) {
  const opts = {
    baseUrl: DEFAULT_BASE_URL,
    concurrency: DEFAULT_CONCURRENCY,
    batchSize: DEFAULT_BATCH_SIZE,
    noMerge: false,
  };

  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (arg === '--help' || arg === '-h') {
      opts.help = true;
      continue;
    }
    if (arg === '--no-merge') {
      opts.noMerge = true;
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
      case 'file':
        opts.file = val;
        break;
      case 'base-url':
        opts.baseUrl = val.replace(/\/+$/, '');
        break;
      case 'token':
        opts.token = val;
        break;
      case 'account':
        opts.account = val;
        break;
      case 'password':
        opts.password = val;
        break;
      case 'email':
        opts.email = val;
        break;
      case 'code':
        opts.code = val;
        break;
      case 'type':
        opts.fileType = val;
        break;
      case 'concurrency':
        opts.concurrency = parsePositiveInt(val, '--concurrency');
        break;
      case 'batch-size':
        opts.batchSize = parsePositiveInt(val, '--batch-size');
        if (opts.batchSize > MAX_BATCH_SIZE) {
          throw new Error(`--batch-size 不能超过 ${MAX_BATCH_SIZE}`);
        }
        break;
      case 'stop-after':
        opts.stopAfter = parsePositiveInt(val, '--stop-after');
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

function printUsage() {
  console.log(`用法:
  node scripts/chunk-upload.mjs --file <path> (--token <jwt> | --account <acc> --password <pwd> | --email <email> --code <6位码>) [选项]

选项:
  --base-url <url>      API 根地址 (默认: ${DEFAULT_BASE_URL})
  --type <ext>          文件类型 mp4/webm/mov (默认按扩展名推断)
  --concurrency <N>     并发上传分片数 (默认: ${DEFAULT_CONCURRENCY})
  --batch-size <N>      每批预签名数量, 1..32 (默认: ${DEFAULT_BATCH_SIZE})
  --stop-after <N>      新上传 N 个分片后主动中断 (不合并, 便于测试断点续传)
  --no-merge            仅上传分片不触发合并`);
}

function inferFileType(filePath, explicitType) {
  if (explicitType) {
    return explicitType.trim();
  }
  const ext = path.extname(filePath).replace(/^\./, '').toLowerCase();
  return ext || 'mp4';
}

function computeFileMd5(filePath) {
  return new Promise((resolve, reject) => {
    const hash = createHash('md5');
    const stream = createReadStream(filePath);
    stream.on('data', (chunk) => hash.update(chunk));
    stream.on('error', reject);
    stream.on('end', () => resolve(hash.digest('hex')));
  });
}

async function apiRequest(baseUrl, apiPath, { method = 'GET', token, body } = {}) {
  const headers = {};
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  const response = await fetch(`${baseUrl}${apiPath}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  let payload;
  try {
    payload = text ? JSON.parse(text) : null;
  } catch {
    throw new Error(`API ${method} ${apiPath} 返回非 JSON (HTTP ${response.status}): ${text.slice(0, 200)}`);
  }
  if (!response.ok || !payload || payload.code !== 0) {
    const code = payload?.code ?? response.status;
    const msg = payload?.message ?? text;
    throw new Error(`API ${method} ${apiPath} 失败 [${code}]: ${msg}`);
  }
  return payload.data;
}

async function resolveToken(opts) {
  if (opts.token) {
    return opts.token.trim();
  }
  if (opts.account && opts.password) {
    const auth = await apiRequest(opts.baseUrl, '/user/loginPassword', {
      method: 'POST',
      body: { account: opts.account, password: opts.password },
    });
    return auth.token;
  }
  if (opts.email && opts.code) {
    const auth = await apiRequest(opts.baseUrl, '/user/loginCode', {
      method: 'POST',
      body: { email: opts.email, code: opts.code },
    });
    return auth.token;
  }
  throw new Error('必须提供 --token，或 --account/--password，或 --email/--code');
}

async function uploadSingleChunk(fileHandle, chunkSizeBytes, presigned) {
  const offset = presigned.chunkIndex * chunkSizeBytes;
  const expectedSize = Number(presigned.expectedSize);
  const buffer = Buffer.allocUnsafe(expectedSize);

  let totalRead = 0;
  while (totalRead < expectedSize) {
    const { bytesRead } = await fileHandle.read(
      buffer,
      totalRead,
      expectedSize - totalRead,
      offset + totalRead
    );
    if (bytesRead === 0) {
      throw new Error(`读取分片 ${presigned.chunkIndex} 提前到达文件末尾`);
    }
    totalRead += bytesRead;
  }

  const form = new FormData();
  for (const [k, v] of Object.entries(presigned.formFields)) {
    form.append(k, String(v));
  }
  form.append('file', new Blob([buffer]), `chunk-${presigned.chunkIndex}`);

  const res = await fetch(presigned.url, {
    method: 'POST',
    body: form,
  });
  if (res.status !== 204 && res.status !== 200) {
    const errBody = await res.text();
    throw new Error(`分片 ${presigned.chunkIndex} 直传 MinIO 失败 (HTTP ${res.status}): ${errBody.slice(0, 300)}`);
  }
}

async function runPool(items, concurrency, workerFn) {
  if (items.length === 0) {
    return;
  }
  let cursor = 0;
  const workers = Array.from({ length: Math.min(concurrency, items.length) }, async () => {
    while (true) {
      const idx = cursor;
      cursor += 1;
      if (idx >= items.length) {
        return;
      }
      await workerFn(items[idx]);
    }
  });
  await Promise.all(workers);
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  if (opts.help) {
    printUsage();
    return;
  }
  if (!opts.file) {
    printUsage();
    throw new Error('缺少必填参数 --file');
  }

  const startedAt = Date.now();
  const fileStat = await stat(opts.file);
  if (!fileStat.isFile()) {
    throw new Error(`路径不是普通文件: ${opts.file}`);
  }
  const sizeBytes = fileStat.size;
  const fileType = inferFileType(opts.file, opts.fileType);

  console.log(`[1/6] 计算文件 MD5: file=${opts.file}, size=${sizeBytes} bytes, type=${fileType}`);
  const fileHash = await computeFileMd5(opts.file);
  console.log(`      md5=${fileHash}`);

  const token = await resolveToken(opts);

  console.log('[2/6] 创建或复用上传会话...');
  const session = await apiRequest(opts.baseUrl, '/file/uploads', {
    method: 'POST',
    token,
    body: { fileHash, sizeBytes, fileType },
  });
  console.log(`      uploadId=${session.uploadId}, status=${session.status}, chunks=${session.chunkCount}, chunkSize=${session.chunkSizeBytes}`);

  if (session.status === 'COMPLETE') {
    console.log(`[秒传命中] 文件已合并完成: fileUrl=${session.fileUrl}`);
    return;
  }

  console.log('[3/6] 查询断点续传进度...');
  const initialProgress = await apiRequest(opts.baseUrl, `/file/uploads/${session.uploadId}/progress`, { token });
  const uploadedSet = new Set(initialProgress.uploadedChunks || []);
  console.log(`      已上传分片: ${uploadedSet.size}/${session.chunkCount}`);

  let newlyUploaded = 0;
  let stoppedEarly = false;
  const fileHandle = await open(opts.file, 'r');

  try {
    console.log(`[4/6] 分批获取预签名并并发直传 (concurrency=${opts.concurrency}, batchSize=${opts.batchSize})...`);
    for (let offset = 0; offset < session.chunkCount; offset += opts.batchSize) {
      const batchEnd = Math.min(session.chunkCount, offset + opts.batchSize);
      let hasMissingInBatch = false;
      for (let i = offset; i < batchEnd; i += 1) {
        if (!uploadedSet.has(i)) {
          hasMissingInBatch = true;
          break;
        }
      }
      if (!hasMissingInBatch) {
        continue;
      }

      const urlBatch = await apiRequest(
        opts.baseUrl,
        `/file/uploads/${session.uploadId}/urls?offset=${offset}&limit=${opts.batchSize}`,
        { token }
      );

      let pending = (urlBatch.urls || []).filter((item) => !uploadedSet.has(item.chunkIndex));
      if (opts.stopAfter !== undefined) {
        const remainingQuota = opts.stopAfter - newlyUploaded;
        if (remainingQuota <= 0) {
          stoppedEarly = true;
          break;
        }
        if (pending.length > remainingQuota) {
          pending = pending.slice(0, remainingQuota);
          stoppedEarly = true;
        }
      }

      await runPool(pending, opts.concurrency, async (presigned) => {
        await uploadSingleChunk(fileHandle, session.chunkSizeBytes, presigned);
        uploadedSet.add(presigned.chunkIndex);
        newlyUploaded += 1;
        console.log(`      分片 ${presigned.chunkIndex + 1}/${session.chunkCount} (index=${presigned.chunkIndex}, size=${presigned.expectedSize}) 上传完成`);
      });

      if (stoppedEarly) {
        break;
      }
    }
  } finally {
    await fileHandle.close();
  }

  if (stoppedEarly || opts.noMerge) {
    console.log(`[已暂停/跳过合并] uploadId=${session.uploadId}, 本次新上传=${newlyUploaded}, 累计=${uploadedSet.size}/${session.chunkCount}`);
    return;
  }

  console.log('[5/6] 校验分片完整性...');
  const finalProgress = await apiRequest(opts.baseUrl, `/file/uploads/${session.uploadId}/progress`, { token });
  const finalCount = (finalProgress.uploadedChunks || []).length;
  if (finalCount !== session.chunkCount) {
    throw new Error(`分片数量不一致: 预期 ${session.chunkCount}, 实际 ${finalCount}`);
  }
  console.log(`      全部分片就绪 (${finalCount}/${session.chunkCount})`);

  console.log('[6/6] 请求服务端合并...');
  const merged = await apiRequest(opts.baseUrl, `/file/uploads/${session.uploadId}/merge`, {
    method: 'POST',
    token,
  });

  const elapsedSec = Math.max(0.001, (Date.now() - startedAt) / 1000);
  const mbps = (sizeBytes / (1024 * 1024)) / elapsedSec;
  console.log(`[完成] uploadId=${merged.uploadId}, status=${merged.status}, fileUrl=${merged.fileUrl}, 耗时=${elapsedSec.toFixed(2)}s, 吞吐=${mbps.toFixed(2)} MB/s`);
}

main().catch((err) => {
  console.error(`[失败] ${err.message}`);
  process.exit(1);
});
