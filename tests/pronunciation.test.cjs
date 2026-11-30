const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const html = fs.readFileSync(path.join(__dirname, '../docs/word-memory.html'), 'utf8');
function appFunction(name) {
  const start = html.indexOf('function ' + name + '(');
  assert.notEqual(start, -1, name);
  return html.slice(start, html.indexOf('\n}', start) + 2);
}
function fixture(stored = null) {
  const cards = {a: {word: 'example'}, b: {word: 'trial', lang: 'en-US'},
    ja: {word: '旅行', lang: 'ja-JP'}, fr: {word: 'ville', lang: 'fr-FR'}, es: {word: 'viaje', lang: 'es-ES'}};
  const visible = {id: 'a'};
  const calls = [];
  const settings = new Map([['wordfolio-english-accent', stored], ['wordfolio-study-v2', 'existing history']]);
  const native = {speak: (word, lang) => calls.push([word, lang]), stopSpeech: () => calls.push('stop')};
  const ctx = vm.createContext({
    localStorage: {getItem: k => settings.get(k), setItem: (k, v) => settings.set(k, v)},
    window: {WordfolioAndroid: native}, byId: id => cards[id], pageRoute: () => 'study', dialog: {open: false},
    main: {querySelectorAll: () => [{dataset: {sound: visible.id}}]},
    icon: () => '', esc: s => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/"/g, '&quot;')
  });
  const run = source => vm.runInContext(source, ctx);
  for (const name of ['readEnglishAccent','setEnglishAccent','stopSpeech','stopHiddenSpeech','speak',
    'pronunciationSettings','showRecordingCredits']) run(appFunction(name));
  run("let englishAccent=readEnglishAccent(), speakingCard=null, lastSpokenWord=''");
  return {ctx, run, calls, settings, native, visible};
}

test('English defaults to US and persists the UK preference without changing learning history or other languages', () => {
  const {run, calls, settings} = fixture('invalid');
  run("speak('a'); setEnglishAccent('en-GB'); speak('b'); speak('ja'); speak('fr'); speak('es')");
  assert.deepEqual(calls, [['example','en-US'], 'stop', ['trial','en-GB'], ['旅行','ja-JP'], ['ville','fr-FR'], ['viaje','es-ES']]);
  assert.equal(settings.get('wordfolio-study-v2'), 'existing history');
  const next = fixture(settings.get('wordfolio-english-accent'));
  next.run("speak('a')");
  assert.deepEqual(next.calls, [['example','en-GB']]);
  assert.match(next.run('pronunciationSettings(true)'), /name="english-accent" value="en-GB" checked/);
});

test('revealing the same word keeps its audio, leaving it cancels the pending recording once', () => {
  const {run, calls, visible} = fixture();
  run("speak('a'); stopHiddenSpeech()");
  assert.equal(calls.length, 1);
  visible.id = 'b';
  run('stopHiddenSpeech(); stopHiddenSpeech()');
  assert.deepEqual(calls, [['example','en-US'], 'stop']);
});

test('attribution search keeps the accents separate and treats source data as text', () => {
  const {run, native, ctx} = fixture();
  const results = {};
  ctx.details = {querySelector: () => results};
  native.recordingCredits = (word, tag) => word === 'trial' && tag === 'en-GB' ?
    JSON.stringify({word, author: '<voice>', license: 'CC BY 4.0'}) : '';
  run("showRecordingCredits(details,'trial')");
  assert.match(results.innerHTML, /trial · 英音/);
  assert.doesNotMatch(results.innerHTML, /美音|<voice>/);
  assert.match(results.innerHTML, /&lt;voice/);
  assert.match(results.innerHTML, /data-recording-credit="license"/);
  run("showRecordingCredits(details,'missing')");
  assert.match(results.textContent, /未收录/);
});
