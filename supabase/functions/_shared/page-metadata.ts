import { parseDocument } from 'npm:htmlparser2@10.1.0';
import { getElementsByTagName, textContent } from 'npm:domutils@3.2.2';

export function extractMetadata(html: string, domain: string) {
  const document = parseDocument(html);
  const clean = (text: string | null | undefined, length: number) => (text ?? '').replace(/\s+/g, ' ').trim().slice(0, length);
  const tags = getElementsByTagName('meta', document.children);
  const meta = (key: string) => tags.find(tag => tag.attribs.property === key || tag.attribs.name === key)?.attribs.content;
  const title = getElementsByTagName('title', document.children)[0];
  return {
    title: clean(meta('og:title') || meta('twitter:title') || (title && textContent(title)) || domain, 200),
    description: clean(meta('og:description') || meta('description') || meta('twitter:description'), 500),
    organizer: clean(meta('og:site_name'), 120),
  };
}
