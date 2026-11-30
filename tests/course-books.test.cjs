// Verify the actual offline course content and its identifiers before publishing.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const base = path.join(__dirname, '../app/src/main/lexicon');
const read = file => JSON.parse(fs.readFileSync(path.join(base, file), 'utf8'));
const expected = {
  medlit:'en-US', medwork:'en-US', gcp:'en-US', fda:'en-US',
  ja_b1:'ja-JP', ja_b2:'ja-JP', fr_b1:'fr-FR', fr_b2:'fr-FR', es_b1:'es-ES', es_b2:'es-ES'
};
test('all specialist and language books are available offline and use stable distinct IDs', () => {
  const ids = new Set(read('words.json').map(row => row[0]));
  const spellings = new Map(Object.keys(expected).map(key => [key,new Set()]));
  const cards = [...read('specialist.json'),...read('languages.json')];
  for (const card of cards) {
    assert.ok(card.id && !ids.has(card.id),card.id);
    ids.add(card.id);
    assert.ok(card.word && card.pos && /[\u3400-\u9fff]/.test(card.meaning),card.word);
    assert.ok(card.books.length,card.id);
    for (const book of card.books) {
      assert.equal(card.lang,expected[book],card.id);
      const list=spellings.get(book);
      const term=card.word.trim().normalize('NFC').toLowerCase();
      assert.ok(!list.has(term),book+' contains duplicate '+term);
      list.add(term);
    }
  }
  for (const [key,words] of spellings) assert.ok(words.size>=4,key+' has too few words for a multiple-choice question');
});
