import { request as httpRequest } from 'node:http';
import { request as httpsRequest } from 'node:https';
import { resolve4, resolve6 } from 'node:dns/promises';
import { createGunzip, createInflate, createBrotliDecompress } from 'node:zlib';
import type { Readable } from 'node:stream';
import ipaddr from 'npm:ipaddr.js@2.2.0';

export class PageError extends Error {
  constructor(public code: string, public blocked = false) { super(code); }
}
const MAX_BYTES = 512_000;
const BLOCKLIST = ['grabify', 'iplogger', 'blasze', 'yip.su', 'phishing'];

export function publicAddress(address: string): boolean {
  try {
    const ip = ipaddr.parse(address);
    // Conservative: exclude mapped/translated IPv6, documentation and special ranges.
    return ip.range() === 'unicast';
  } catch { return false; }
}

export function pageUrl(raw: string): URL {
  let url: URL;
  try { url = new URL(raw); } catch { throw new PageError('Invalid URL', true); }
  const host = url.hostname.replace(/^\[|\]$/g, '');
  const isStandardPort = !url.port || (url.protocol === 'https:' && url.port === '443') || (url.protocol === 'http:' && url.port === '80');
  if (raw.length > 2048 || !['https:', 'http:'].includes(url.protocol) || url.username || url.password || !isStandardPort ||
      !host.includes('.') && !host.includes(':') || host.endsWith('.') ||
      /(^|\.)(localhost|local|internal|home|test|invalid)$/.test(host) ||
      (ipaddr.isValid(host) && !publicAddress(host)) ||
      BLOCKLIST.some(part => `${host}${url.pathname}`.toLowerCase().includes(part))) {
    throw new PageError('Destination is not allowed', true);
  }
  url.hash = '';
  return url;
}

export async function resolvePublic(hostname: string): Promise<string> {
  const host = hostname.replace(/^\[|\]$/g, '');
  if (ipaddr.isValid(host)) {
    if (!publicAddress(host)) throw new PageError('Destination is not allowed', true);
    return host;
  }
  const results = await Promise.allSettled([resolve4(host), resolve6(host)]);
  // Only a missing record family is acceptable; resolver failures fail closed.
  for (const result of results) {
    if (result.status === 'rejected' && !['ENODATA', 'ENOTFOUND'].includes(result.reason?.code)) {
      throw new PageError('DNS lookup failed');
    }
  }
  const addresses = results.flatMap(r => r.status === 'fulfilled' ? r.value : []);
  if (!addresses.length) throw new PageError('DNS lookup failed');
  if (!addresses.every(publicAddress)) throw new PageError('Destination is not allowed', true);
  return addresses[0];
}

export type Hop = { status: number; location?: string; html: string };
// Connect to the validated address directly: no second DNS lookup (rebinding).
// Preserve Host and TLS SNI/certificate verification for the original hostname.
export function requestPinned(url: URL, address: string, signal: AbortSignal): Promise<Hop> {
  return new Promise((resolve, reject) => {
    const request = url.protocol === 'https:' ? httpsRequest : httpRequest;
    const req = request({
      hostname: address, port: Number(url.port) || (url.protocol === 'https:' ? 443 : 80),
      servername: url.hostname.replace(/^\[|\]$/g, ''),
      path: url.pathname + url.search, method: 'GET', agent: false, signal,
      headers: { Host: url.host, 'User-Agent': 'VulnSpaceBot/1.0', Accept: 'text/html,application/xhtml+xml', 'Accept-Encoding': 'gzip, deflate, br, identity' },
    }, res => {
      const status = res.statusCode ?? 0;
      if ([301, 302, 303, 307, 308].includes(status)) {
        res.destroy(); resolve({ status, location: res.headers.location, html: '' }); return;
      }
      if (status < 200 || status >= 300) { res.destroy(); reject(new PageError('Page unavailable')); return; }
      const type = (res.headers['content-type'] ?? '').split(';')[0].trim().toLowerCase();
      if (!['text/html', 'application/xhtml+xml'].includes(type)) {
        res.destroy(); reject(new PageError('Unsupported page type')); return;
      }
      const encoding = (res.headers['content-encoding'] ?? 'identity').trim().toLowerCase();
      if (!['identity', 'gzip', 'deflate', 'br'].includes(encoding)) {
        res.destroy(); reject(new PageError('Unsupported page type')); return;
      }
      let stream: Readable;
      try {
        if (encoding === 'gzip') {
          stream = res.pipe(createGunzip());
        } else if (encoding === 'deflate') {
          stream = res.pipe(createInflate());
        } else if (encoding === 'br') {
          stream = res.pipe(createBrotliDecompress());
        } else {
          stream = res;
        }
      } catch (err) {
        res.destroy();
        reject(new PageError('Page unavailable'));
        return;
      }
      if (Number(res.headers['content-length']) > MAX_BYTES && encoding === 'identity') {
        res.destroy(); stream.destroy(); reject(new PageError('Page too large')); return;
      }
      let size = 0;
      const chunks: Uint8Array[] = [];
      stream.on('data', (chunk: Uint8Array) => {
        size += chunk.length;
        if (size > MAX_BYTES) {
          stream.destroy();
          res.destroy();
          reject(new PageError('Page too large'));
        } else {
          chunks.push(chunk);
        }
      });
      stream.on('error', (err) => {
        res.destroy();
        reject(err instanceof PageError ? err : new PageError('Page unavailable'));
      });
      res.on('error', reject);
      stream.on('end', () => {
        const bytes = new Uint8Array(size);
        let offset = 0;
        for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length; }
        resolve({ status, html: new TextDecoder().decode(bytes) });
      });
    });
    req.on('error', reject);
    req.end();
  });
}

export async function fetchPage(raw: string, dependencies = { resolve: resolvePublic, request: requestPinned }) {
  const signal = AbortSignal.timeout(9000);
  let url = pageUrl(raw);
  let insecure = url.protocol === 'http:';
  // Race also bounds DNS resolution; a timed-out lookup must never start a request.
  const work = async () => {
    for (let redirects = 0; redirects <= 3; redirects++) {
      const address = await dependencies.resolve(url.hostname);
      signal.throwIfAborted();
      const response = await dependencies.request(url, address, signal);
      if (![301, 302, 303, 307, 308].includes(response.status)) {
        return { html: response.html, finalUrl: url.href, insecure };
      }
      if (!response.location || redirects === 3) throw new PageError('Too many redirects');
      url = pageUrl(new URL(response.location, url).href);
      insecure ||= url.protocol === 'http:';
    }
    throw new PageError('Too many redirects');
  };
  let listener: () => void = () => {};
  try {
    return await Promise.race([work(), new Promise<never>((_, reject) => {
      listener = () => reject(new PageError('Page timed out'));
      signal.addEventListener('abort', listener, { once: true });
    })]);
  } finally { signal.removeEventListener('abort', listener); }
}
