const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const main = path.join(__dirname, '../app/src/main');
const pronunciation = path.join(main, 'assets/pronunciation');
const audio = path.join(pronunciation, 'audio');
const rows = fs.readFileSync(path.join(pronunciation, 'recordings.tsv'), 'utf8')
  .trimEnd().split('\n').map(line => line.split('\t'));

test('recordings match a shipped headword in the indicated language and include attribution', () => {
  const readBook = name => JSON.parse(fs.readFileSync(path.join(main, 'lexicon', name), 'utf8'));
  const terms = new Map();
  function add(language, word) {
    if (!terms.has(language)) terms.set(language, new Set());
    terms.get(language).add(word);
  }
  for (const [word] of readBook('words.json')) add('en', word);
  for (const card of readBook('specialist.json')) add('en', card.word);
  for (const card of readBook('languages.json')) add(card.lang.split('-')[0], card.word);

  const seen = new Set();
  for (const row of rows) {
    assert.equal(row.length, 6);
    const [tag, word, filename, author, license, url] = row;
    assert.ok(terms.get(tag.split('-')[0])?.has(word), `${tag} / ${word}`);
    if (tag.startsWith('en')) assert.ok(tag === 'en-US' || tag === 'en-GB');
    const key = `${tag}\t${word}`;
    assert.ok(!seen.has(key), key);
    seen.add(key);
    assert.ok(filename && author && license, key);
    assert.equal(new URL(url).origin, 'https://creativecommons.org');
  }
});

test('bundled clips are indexed and include a word with distinct offline UK and US recordings', () => {
  const clips = new Set(fs.readdirSync(audio));
  const recorded = new Set();
  const british = new Map(), american = new Map();
  for (const [tag, word, title] of rows) {
    const file = title.replaceAll(' ', '_');
    if (!clips.has(file)) continue;
    recorded.add(file);
    if (tag === 'en-GB') british.set(word, file);
    if (tag === 'en-US') american.set(word, file);
  }
  assert.deepEqual(recorded, clips);
  assert.ok([...british].some(([word, file]) => american.has(word) && american.get(word) !== file));
  for (const file of clips) {
    const bytes = fs.readFileSync(path.join(audio, file));
    const magic = bytes.toString('ascii', 0, 4);
    assert.ok(bytes.length > 4 && (magic === 'RIFF' || magic === 'OggS' ||
      magic.startsWith('ID3') || (bytes[0] === 255 && (bytes[1] & 224) === 224)), file);
  }
});
