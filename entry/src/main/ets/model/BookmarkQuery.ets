import { StreamFilter } from '../common/Constants';
import { Bookmark } from './Bookmark';

export enum BookmarkSort {
  CREATED_DESC = 0,
  DOMAIN_ASC = 1,
  CREATED_ASC = 2,
  TITLE_ASC = 3
}

// Single source for sort labels, menu order and SQL ordering. Adding a mode
// touches the enum plus this list; DAO and UI read from here.
export class BookmarkSortOption {
  value: number;
  label: string;
  orderSql: string;

  constructor(value: number, label: string, orderSql: string) {
    this.value = value;
    this.label = label;
    this.orderSql = orderSql;
  }
}

export const BOOKMARK_SORT_OPTIONS: BookmarkSortOption[] = [
  new BookmarkSortOption(BookmarkSort.CREATED_DESC, '最新', 'created_at DESC'),
  new BookmarkSortOption(BookmarkSort.CREATED_ASC, '最早', 'created_at ASC'),
  new BookmarkSortOption(
    BookmarkSort.TITLE_ASC,
    '标题 A–Z',
    '(title_initial = \'\' OR title_initial = \'#\') ASC, title_sort_key ASC, created_at DESC, id ASC'
  ),
  new BookmarkSortOption(BookmarkSort.DOMAIN_ASC, '域名', 'domain ASC, created_at DESC')
];

export function sortLabelOf(value: number): string {
  for (let i = 0; i < BOOKMARK_SORT_OPTIONS.length; i++) {
    if (BOOKMARK_SORT_OPTIONS[i].value === value) {
      return BOOKMARK_SORT_OPTIONS[i].label;
    }
  }
  return BOOKMARK_SORT_OPTIONS[0].label;
}

export function sortOrderOf(value: number): string {
  for (let i = 0; i < BOOKMARK_SORT_OPTIONS.length; i++) {
    if (BOOKMARK_SORT_OPTIONS[i].value === value) {
      return BOOKMARK_SORT_OPTIONS[i].orderSql;
    }
  }
  return BOOKMARK_SORT_OPTIONS[0].orderSql;
}

export function normalizeSort(value: number): number {
  for (let i = 0; i < BOOKMARK_SORT_OPTIONS.length; i++) {
    if (BOOKMARK_SORT_OPTIONS[i].value === value) {
      return value;
    }
  }
  return BookmarkSort.CREATED_DESC;
}

export class BookmarkQuery {
  filter: number = StreamFilter.ALL;
  tag: string = '';
  keyword: string = '';
  sort: number = BookmarkSort.CREATED_DESC;
  // Direct-membership filter: '' = no folder constraint, otherwise exact folder_id match.
  folderId: string = '';
}

export class BookmarkPage {
  items: Bookmark[] = [];
  hasMore: boolean = false;
  // id -> matched body snippet. A present key means the row's snapshot body
  // matched the keyword; an empty snippet still marks a body hit.
  bodyHits: Map<string, string> = new Map<string, string>();
}
