// Run with node --test tests/*.test.cjs
const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const read = name => fs.readFileSync(path.join(__dirname, '..', name), 'utf8');
const html = read('docs/word-memory.html');
const oldRows = JSON.parse(read('app/src/main/lexicon/curated.json'));
const dictionary = read('app/src/main/lexicon/words.json');
const script = html.slice(html.indexOf('const Memory ='), html.indexOf('function navItem'))
  .replace('/*wordfolio-native:lexicon*/ []', () => dictionary)
  .replace('/*wordfolio-native:specialist*/ []', () => read('app/src/main/lexicon/specialist.json'))
  .replace('/*wordfolio-native:languages*/ []', () => read('app/src/main/lexicon/languages.json'));
const storageKey = 'wordfolio-study-v2';

function boot(storage) {
  const context = vm.createContext({
    localStorage: { getItem: key => storage.get(key), setItem: (key,v) => storage.set(key,v) },
    window: {WordfolioAndroid: {}}, document: {querySelector: () => null},
    matchMedia: () => ({matches: false})
  });
  vm.runInContext(script, context);
  return expr => JSON.parse(vm.runInContext('JSON.stringify(' + expr + ')', context));
}

test('1.0.0 records survive catalog expansion, sparse saving, and another restart', () => {
  const records = oldRows.map(([id, ipa, pos, meaning, example, translation, books]) => ({
    id, word:id, ipa, pos, meaning, example, translation, books, halfLife:null, lastDay:null, dueDay:null
  }));
  assert.equal(records.length, 84);
  Object.assign(records[0], {halfLife:4.2,lastDay:20800,dueDay:20801});
  Object.assign(records[2], {halfLife:16,lastDay:20796,dueDay:20803});
  const old = {
    version:3, activeBook:'ielts', cards:records,
    session:{ids:['retain','adapt'],items:[{id:'adapt',kind:'new'}],kinds:['first','new'],done:['retain'],missed:['retain'],eventStart:0,revealed:false,
      undo:{eventLength:0, card:{...records[0],halfLife:null,lastDay:null,dueDay:null}, session:{ids:['retain','adapt'],items:[{id:'retain',kind:'first'},{id:'adapt',kind:'new'}]}}},
    parked:{toefl:{ids:['lecture'],items:[{id:'lecture',kind:'new'}],revealed:true}},
    events:[{id:'retain',day:20800,book:'ielts',kind:'first',grade:'again',retry:false}],
    results:[{book:'ielts',day:20796,ids:['convey'],missed:[],schedule:[{id:'convey',due:20803}]}]
  };
  const storage = new Map([[storageKey,JSON.stringify(old)]]);
  const readState = boot(storage);
  assert.equal(readState("data.cards.filter(c=>c.books.some(k=>k==='ielts'||k==='toefl')).length"),9109);
  assert.equal(readState('new Set(data.cards.map(c=>c.id)).size'),readState('data.cards.length'));
  assert.deepEqual(readState("['ielts','toefl'].map(k=>scopedCards(k).length)"),[5056,6977]);
  assert.equal(readState("data.cards.filter(c=>c.books.includes('ielts') && c.books.includes('toefl')).length"),2924);
  const index = new Map(readState('data.cards').map(c => [c.id,c]));
  for(const previous of records) {
    const current = index.get(previous.id);
    assert.equal(current.word,previous.word);
    for (const value of ['halfLife','lastDay','dueDay','meaning','example']) assert.equal(current[value],previous[value]);
    for (const book of previous.books) assert.ok(current.books.includes(book));
  }
  assert.equal(readState('data.cards.filter(c=>c.dueDay!==null).length'),2);
  const history = ['activeBook','session','parked','events','results'];
  for(const key of history) assert.deepEqual(readState('data.'+key), old[key]);
  readState('(save(),true)');
  const saved = JSON.parse(storage.get(storageKey));
  assert.equal(saved.version,4);
  assert.equal(saved.cards.length,2);
  assert.deepEqual(Object.keys(saved.cards[0]).sort(),['dueDay','halfLife','id','lastDay']);
  const restart = boot(storage);
  assert.deepEqual(restart('data'),readState('data'));
});
