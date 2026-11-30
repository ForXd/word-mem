// Run with node --test tests/study-navigation.test.cjs. The Android build uses this same offline script.
const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');

const html = fs.readFileSync(path.join(__dirname, '../docs/word-memory.html'), 'utf8');
const lines = html.split('\n');
const memoryStart = html.indexOf('const Memory =');
const memory = html.slice(memoryStart, html.indexOf('\n})();', memoryStart) + 6);

function fromApp(name) {
  const start = lines.findIndex(line => line.startsWith('function ' + name + '('));
  assert.notEqual(start, -1, 'Missing app function ' + name);
  if (lines[start].endsWith('}')) return lines[start];
  const end = lines.findIndex((line, index) => index > start && line.startsWith('}'));
  return lines.slice(start, end + 1).join('\n');
}

function fixture(kinds) {
  const day = 1100;
  const cards = kinds.map((kind, i) => ({
    id: 'w' + i, word: 'Word' + i, meaning: '词',
    lastDay: kind === 'new' ? null : day - 8,
    halfLife: kind === 'new' ? null : 8,
    dueDay: kind === 'new' ? null : day - 6
  }));
  const ids = cards.map(card => card.id);
  const session = {
    ids, kinds, items: ids.map((id, i) => ({id, kind: kinds[i]})),
    revealed: false, last: null, undo: null, done: [], missed: []
  };
  const ctx = vm.createContext({
    data: {activeBook: 'ielts', cards, events: [], results: [], session},
    today: () => day,
    save() {}, render() {}, animateFolio() {}, main: {querySelector() {}},
    motionTime: {enter: 240}, search: '', filter: 'missed', route: 'study'
  });
  const run = code => vm.runInContext(code, ctx);
  run(memory);
  run(`
    function byId(id) {return data.cards.find(card => card.id === id)}
    function scopedCards() {return data.cards}
    function goto(r) {route = r}
    function pageRoute() {return route}
  `);
  for (const name of ['studyTrail', 'rememberFace', 'learn', 'grade', 'moveStudyWord',
    'undoLast', 'completeSession', 'searchText', 'libraryMatches']) run(fromApp(name));
  return {ctx, run, day};
}

test('paging through teaching and first recall schedules tomorrow without claiming recall', () => {
  const {ctx, run, day} = fixture(['new', 'new', 'new']);
  for (let i = 0; i < 6; i++) run('moveStudyWord(1)');
  assert.equal(ctx.route, 'summary');
  assert.equal(ctx.data.session, null);
  assert.equal(ctx.data.events.length, 3);
  assert.ok(ctx.data.events.every(e => e.grade === null && e.kind === 'first'));
  assert.ok(ctx.data.cards.every(c => c.halfLife === null && c.lastDay === null && c.dueDay === day + 1));
  assert.equal(ctx.data.results[0].browsed.length, 3);
  assert.equal(ctx.data.results[0].missed.length, 0);
  assert.equal(run('Memory.makeQueue(data.cards, today(), 5).length'), 0);
  assert.equal(run('Memory.makeQueue(data.cards, today() + 1, 5).length'), 3);
});

test('a previous face can be revisited across reload without changing ratings or undo', () => {
  const {ctx, run, day} = fixture(['review', 'review', 'review']);
  run('moveStudyWord(-1)');
  assert.equal(ctx.data.events.length, 0);
  run('data.session.revealed = true; grade("again"); moveStudyWord(1)');
  const snapshot = () => JSON.stringify([ctx.data.events, ctx.data.cards, ctx.data.session.done]);
  const original = snapshot();
  run('moveStudyWord(-1); moveStudyWord(-1)');
  assert.equal(ctx.data.session.lookback, 2);
  run('data.session = JSON.parse(JSON.stringify(data.session)); moveStudyWord(1); moveStudyWord(1)');
  assert.equal(ctx.data.session.lookback, 0);
  assert.equal(snapshot(), original);
  assert.equal(ctx.data.cards[1].dueDay, day + 1);
  assert.equal(ctx.data.cards[1].lastDay, day - 8);
  assert.equal(ctx.data.cards[1].halfLife, 8);
  run('undoLast()');
  assert.equal(ctx.data.cards[1].dueDay, day - 6);
  assert.equal(ctx.data.events.length, 1);
});

test('updating a partially finished legacy group makes its completed words available for lookback', () => {
  const {ctx, run} = fixture(['review', 'review']);
  run('data.session.done.push(data.session.items.shift().id); data.session.revealed = true');
  run('moveStudyWord(-1)');
  assert.equal(ctx.data.session.trail[0].id, 'w0');
  assert.equal(ctx.data.session.lookback, 1);
  run('grade("good"); moveStudyWord(-1); moveStudyWord(1)');
  assert.equal(ctx.data.session.lookback, 0);
  assert.equal(ctx.data.session.items[0].id, 'w1');
  assert.equal(ctx.data.session.revealed, true);
  assert.equal(ctx.data.events.length, 0);
});

test('the missed filter uses the last explicit first-pass rating and case-insensitive spelling', () => {
  const {ctx, run} = fixture(['review', 'review']);
  ctx.data.events.push(
    {id: 'w0', grade: 'again'},
    {id: 'w0', grade: 'good', retry: true},
    {id: 'w0', grade: null},
    {id: 'w1', grade: null}
  );
  ctx.search = 'wOrD';
  assert.equal(run('libraryMatches().map(c => c.id).join()'), 'w0');
  ctx.data.events.push({id: 'w0', grade: 'good'}, {id: 'w0', grade: null});
  assert.equal(run('libraryMatches().length'), 0);
});
