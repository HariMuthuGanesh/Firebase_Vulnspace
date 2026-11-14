import { strict as assert } from 'node:assert';
import { fetchPage, pageUrl, publicAddress, requestPinned } from './safe-page.ts';
import { extractMetadata } from './page-metadata.ts';

Deno.test('rejects private, special, encoded and credential-bearing destinations', () => {
  for (const host of ['127.0.0.1','0.0.0.0','10.1.2.3','169.254.169.254','172.16.0.1','192.168.1.1',
    '100.64.0.1','192.0.2.1','224.0.0.1','::1','::','fc00::1','fe80::1','::ffff:127.0.0.1','2001:db8::1']) {
    assert.equal(publicAddress(host), false, host);
  }
  for (const raw of ['http://2130706433','http://0x7f000001','http://127.1','http://[::ffff:127.0.0.1]',
    'http://localhost','http://metadata.google.internal','https://example.com:444', 'https://user:pass@example.com','file:///etc/passwd']) {
    assert.throws(() => pageUrl(raw), Error, raw);
  }
  assert.equal(pageUrl('https://example.com/a#fragment').href, 'https://example.com/a');
  assert.equal(pageUrl('https://example.com:443/a').href, 'https://example.com/a');
  assert.equal(pageUrl('http://example.com:80/a').href, 'http://example.com/a');
  assert.equal(publicAddress('8.8.8.8'), true);
  assert.equal(publicAddress('2606:4700:4700::1111'), true);
});

Deno.test('validates redirects before connecting and preserves final URL', async () => {
  let requests = 0;
  await assert.rejects(fetchPage('https://example.com', {
    resolve: async () => '8.8.8.8',
    request: async () => { requests++; return { status: 302, location: 'http://169.254.169.254/latest', html: '' }; },
  }));
  assert.equal(requests, 1);
  requests = 0;
  const result = await fetchPage('https://example.com', {
    resolve: async () => '8.8.8.8',
    request: async () => ++requests === 1 ? { status: 302, location: '/event', html: '' } : { status: 200, html: '<title>Event</title>' },
  });
  assert.equal(result.finalUrl, 'https://example.com/event');
  assert.equal(result.insecure, false);
});

Deno.test('limits redirect loops', async () => {
  let count = 0;
  await assert.rejects(fetchPage('https://example.com', { resolve: async () => '8.8.8.8',
    request: async () => { count++; return { status: 302, location: '/', html: '' }; } }));
  assert.equal(count, 4);
});

Deno.test('HTML parser handles attribute order, quotes, entities and fallbacks', () => {
  const meta = extractMetadata(`<title>Fallback</title><meta content="It's &amp; &#65;" property='og:title'>
    <meta content='A &quot;quoted&quot; description' name=description><meta property=og:site_name content=Organizer>`, 'example.com');
  assert.equal(meta.title, "It's & A");
  assert.equal(meta.description, 'A "quoted" description');
  assert.equal(meta.organizer, 'Organizer');
  assert.equal(extractMetadata('', 'example.com').title, 'example.com');
});

Deno.test('pinned transport bounds streamed downloads and rejects non-HTML', async () => {
  const { createServer } = await import('node:http');
  const { gzipSync } = await import('node:zlib');
  const server = createServer((req, res) => {
    if (req.url === '/binary') { res.writeHead(200, { 'Content-Type': 'application/octet-stream' }); res.end('binary'); }
    else if (req.url === '/large') { res.writeHead(200, { 'Content-Type': 'text/html' }); res.end('x'.repeat(512001)); }
    else if (req.url === '/gzip') { res.writeHead(200, { 'Content-Type': 'text/html', 'Content-Encoding': 'gzip' }); res.end(gzipSync('<title>compressed</title>')); }
    else { res.writeHead(200, { 'Content-Type': 'text/html' }); res.end('<title>ok</title>'); }
  });
  await new Promise<void>(resolve => server.listen(0, '127.0.0.1', resolve));
  const port = (server.address() as { port: number }).port;
  try {
    const base = `http://example.com:${port}`;
    const request = (path: string) => requestPinned(new URL(base+path), '127.0.0.1', AbortSignal.timeout(2000));
    assert.equal((await request('/')).html, '<title>ok</title>');
    assert.equal((await request('/gzip')).html, '<title>compressed</title>');
    await assert.rejects(request('/binary'), /Unsupported/);
    await assert.rejects(request('/large'), /too large/);
  } finally { await new Promise<void>(resolve => server.close(() => resolve())); }
});
