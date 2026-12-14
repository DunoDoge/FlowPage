import { describe, it, expect } from '@ohos/hypium';
import { SortKey } from '../../../main/ets/common/SortKey';

export default function sortKeyTest() {
  describe('SortKeyTest', () => {
    it('ordersChineseByPinyinNotCodePoint', 0, () => {
      const anhui = SortKey.keyOf('安徽', 'https://a.example.com/x');
      const beijing = SortKey.keyOf('北京', 'https://b.example.com/x');
      const shanghai = SortKey.keyOf('上海', 'https://c.example.com/x');
      expect(anhui < beijing).assertTrue();
      expect(beijing < shanghai).assertTrue();
    });

    it('ignoresLatinCase', 0, () => {
      expect(SortKey.keyOf('Apple', 'https://a.example.com/x'))
        .assertEqual(SortKey.keyOf('apple', 'https://a.example.com/x'));
    });

    it('derivesLatinFirstLetter', 0, () => {
      expect(SortKey.initialOf(SortKey.keyOf('北京', 'https://b.example.com/x'))).assertEqual('B');
      expect(SortKey.initialOf(SortKey.keyOf('apple', 'https://a.example.com/x'))).assertEqual('A');
      expect(SortKey.initialOf(SortKey.keyOf('Banana', 'https://b.example.com/x'))).assertEqual('B');
    });

    it('bucketsNonLettersUnderHash', 0, () => {
      expect(SortKey.initialOf(SortKey.keyOf('123 条', 'https://n.example.com/x'))).assertEqual('#');
      expect(SortKey.initialOf(SortKey.keyOf('!hello', 'https://n.example.com/x'))).assertEqual('#');
      expect(SortKey.initialOf('')).assertEqual('#');
    });

    it('fallsBackToDomainForEmptyTitle', 0, () => {
      const key = SortKey.keyOf('   ', 'https://Example.com/path');
      expect(key.indexOf('example.com') >= 0).assertTrue();
      expect(SortKey.initialOf(key)).assertEqual('E');
    });

    it('returnsEmptyKeyWhenTitleAndUrlAreEmpty', 0, () => {
      expect(SortKey.keyOf('', '')).assertEqual('');
      expect(SortKey.initialOf('')).assertEqual('#');
    });

    it('doesNotThrowOnUnconvertibleInput', 0, () => {
      const key = SortKey.keyOf('🚀 发射', 'https://rocket.example.com/x');
      expect(key.length > 0).assertTrue();
      expect(SortKey.initialOf(key)).assertEqual('#');
    });
  });
}
