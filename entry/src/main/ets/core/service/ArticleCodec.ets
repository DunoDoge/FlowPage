import { ArticleBlock, ArticleBlockType, ArticleDocument, ArticleLink } from '../../model/Article';

const HEADER_V1: string = 'FLOWPAGE-ARTICLE-1';
const HEADER_V2: string = 'FLOWPAGE-ARTICLE-2';
const HEADER_V3: string = 'FLOWPAGE-ARTICLE-3';
const HEADER_V4: string = 'FLOWPAGE-ARTICLE-4';
const MAX_LINKS_PER_BLOCK: number = 100;

export class ArticleCodec {
  static encode(document: ArticleDocument): string {
    const lines: string[] = [HEADER_V4];
    for (let i = 0; i < document.blocks.length; i++) {
      const block = document.blocks[i];
      if (block.type === ArticleBlockType.IMAGE) {
        if (block.imageUrl.length === 0) {
          continue;
        }
        lines.push(`img\t${ArticleCodec.escape(block.imageUrl)}\t${ArticleCodec.escape(block.imageAlt)}` +
          `\t${block.imageWidth}\t${block.imageHeight}`);
        continue;
      }
      if (block.type === ArticleBlockType.VIDEO) {
        if (block.videoPageUrl.length === 0) {
          continue;
        }
        lines.push(`video\t${ArticleCodec.escape(block.videoPlatform)}` +
          `\t${ArticleCodec.escape(block.videoPageUrl)}\t${ArticleCodec.escape(block.videoVid)}` +
          `\t${ArticleCodec.escape(block.videoCover)}\t${ArticleCodec.escape(block.videoTitle)}` +
          `\t${block.videoDuration}\t${ArticleCodec.escape(block.videoDesc)}`);
        continue;
      }
      if (block.text.length === 0) {
        continue;
      }
      lines.push(`${ArticleCodec.typeCode(block)}\t${ArticleCodec.escape(block.text)}\t${ArticleCodec.encodeLinks(block.links)}`);
    }
    return lines.join('\n');
  }

  static decode(text: string): ArticleDocument {
    if (text.length === 0) {
      return new ArticleDocument();
    }
    const normalized = text.split('\r\n').join('\n').split('\r').join('\n');
    const lines = normalized.split('\n');
    const isV1 = lines[0] === HEADER_V1;
    const isV2 = lines[0] === HEADER_V2;
    const isV3 = lines[0] === HEADER_V3;
    const isV4 = lines[0] === HEADER_V4;
    if (!isV1 && !isV2 && !isV3 && !isV4) {
      return ArticleDocument.fromPlainText(normalized);
    }
    const blocks: ArticleBlock[] = [];
    for (let i = 1; i < lines.length; i++) {
      const line = lines[i];
      if (line.length === 0) {
        continue;
      }
      const fields = line.split('\t');
      if (fields.length < 2) {
        continue;
      }
      const code = fields[0];
      if ((isV3 || isV4) && code === 'img') {
        const image = ArticleCodec.decodeImage(fields);
        if (image !== undefined) {
          blocks.push(image);
        }
        continue;
      }
      if (isV4 && code === 'video') {
        const video = ArticleCodec.decodeVideo(fields);
        if (video !== undefined) {
          blocks.push(video);
        }
        continue;
      }
      let content = fields[1];
      let linkField = '';
      if ((isV2 || isV3 || isV4) && fields.length > 2) {
        linkField = fields[2];
      }
      const unescaped = ArticleCodec.unescape(content);
      if (unescaped.length === 0) {
        continue;
      }
      const block = ArticleCodec.blockOf(code, unescaped);
      block.links = ArticleCodec.decodeLinks(linkField, unescaped.length);
      blocks.push(block);
    }
    const document = new ArticleDocument();
    document.blocks = blocks;
    return document;
  }

  private static decodeImage(fields: string[]): ArticleBlock | undefined {
    const url = ArticleCodec.unescape(fields[1]);
    if (url.length === 0) {
      return undefined;
    }
    const alt = fields.length > 2 ? ArticleCodec.unescape(fields[2]) : '';
    const width = fields.length > 3 ? parseInt(fields[3], 10) : 0;
    const height = fields.length > 4 ? parseInt(fields[4], 10) : 0;
    return ArticleBlock.image(
      url,
      alt,
      isNaN(width) || width < 0 ? 0 : width,
      isNaN(height) || height < 0 ? 0 : height
    );
  }

  // Field-count tolerant: legacy 7-field video lines decode with empty desc.
  private static decodeVideo(fields: string[]): ArticleBlock | undefined {
    const platform = fields.length > 1 ? ArticleCodec.unescape(fields[1]) : '';
    const pageUrl = fields.length > 2 ? ArticleCodec.unescape(fields[2]) : '';
    if (pageUrl.length === 0) {
      return undefined;
    }
    const vid = fields.length > 3 ? ArticleCodec.unescape(fields[3]) : '';
    const cover = fields.length > 4 ? ArticleCodec.unescape(fields[4]) : '';
    const title = fields.length > 5 ? ArticleCodec.unescape(fields[5]) : '';
    const duration = fields.length > 6 ? parseInt(fields[6], 10) : 0;
    const desc = fields.length > 7 ? ArticleCodec.unescape(fields[7]) : '';
    return ArticleBlock.video(
      platform,
      pageUrl,
      vid,
      cover,
      title,
      isNaN(duration) || duration < 0 ? 0 : duration,
      desc
    );
  }

  private static encodeLinks(links: ArticleLink[]): string {
    if (links.length === 0) {
      return '';
    }
    const parts: string[] = [];
    const limit = Math.min(links.length, MAX_LINKS_PER_BLOCK);
    for (let i = 0; i < limit; i++) {
      const link = links[i];
      if (link.url.length === 0 || link.end <= link.start) {
        continue;
      }
      let encoded = '';
      try {
        encoded = encodeURIComponent(link.url);
      } catch (error) {
        continue;
      }
      parts.push(`${link.start},${link.end},${encoded}`);
    }
    return parts.join(';');
  }

  private static decodeLinks(field: string, textLength: number): ArticleLink[] {
    const links: ArticleLink[] = [];
    if (field.length === 0) {
      return links;
    }
    const parts = field.split(';');
    for (let i = 0; i < parts.length; i++) {
      const fields = parts[i].split(',');
      if (fields.length !== 3) {
        continue;
      }
      const start = parseInt(fields[0], 10);
      const end = parseInt(fields[1], 10);
      if (isNaN(start) || isNaN(end) || start < 0 || end <= start || end > textLength) {
        continue;
      }
      let url = '';
      try {
        url = decodeURIComponent(fields[2]);
      } catch (error) {
        continue;
      }
      if (url.length === 0) {
        continue;
      }
      links.push(ArticleLink.of(start, end, url));
      if (links.length >= MAX_LINKS_PER_BLOCK) {
        break;
      }
    }
    return links;
  }

  private static typeCode(block: ArticleBlock): string {
    if (block.type === ArticleBlockType.HEADING) {
      const level = block.level < 1 ? 1 : (block.level > 6 ? 6 : block.level);
      return `h${level}`;
    }
    if (block.type === ArticleBlockType.QUOTE) {
      return 'q';
    }
    if (block.type === ArticleBlockType.LIST_ITEM) {
      return 'li';
    }
    if (block.type === ArticleBlockType.CODE) {
      return 'c';
    }
    return 'p';
  }

  private static blockOf(code: string, text: string): ArticleBlock {
    if (code.length === 2 && code.charAt(0) === 'h') {
      const level = parseInt(code.substring(1), 10);
      if (!isNaN(level) && level >= 1 && level <= 6) {
        return ArticleBlock.of(ArticleBlockType.HEADING, level, text);
      }
    }
    if (code === 'q') {
      return ArticleBlock.of(ArticleBlockType.QUOTE, 0, text);
    }
    if (code === 'li') {
      return ArticleBlock.of(ArticleBlockType.LIST_ITEM, 0, text);
    }
    if (code === 'c') {
      return ArticleBlock.of(ArticleBlockType.CODE, 0, text);
    }
    return ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, text);
  }

  private static escape(text: string): string {
    let escaped = '';
    for (let i = 0; i < text.length; i++) {
      const ch = text.charAt(i);
      if (ch === '\\') {
        escaped = `${escaped}\\\\`;
      } else if (ch === '\n') {
        escaped = `${escaped}\\n`;
      } else if (ch === '\r') {
        continue;
      } else if (ch === '\t') {
        escaped = `${escaped}\\t`;
      } else {
        escaped = `${escaped}${ch}`;
      }
    }
    return escaped;
  }

  private static unescape(text: string): string {
    let plain = '';
    let index = 0;
    while (index < text.length) {
      const ch = text.charAt(index);
      if (ch === '\\' && index + 1 < text.length) {
        const next = text.charAt(index + 1);
        if (next === 'n') {
          plain = `${plain}\n`;
          index = index + 2;
          continue;
        }
        if (next === 't') {
          plain = `${plain}\t`;
          index = index + 2;
          continue;
        }
        if (next === '\\') {
          plain = `${plain}\\`;
          index = index + 2;
          continue;
        }
      }
      plain = `${plain}${ch}`;
      index = index + 1;
    }
    return plain;
  }
}
