const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');

const source = fs.readFileSync(path.join(__dirname, '../docs/word-memory.html'), 'utf8');
function block(start, end) {
  const pos = source.indexOf(start);
  const stop = source.indexOf(end, pos + start.length);
  assert.ok(pos >= 0 && stop > pos, start);
  return source.slice(pos, stop);
}

function setup(words = ['保持', '适应', '传达', '获得']) {
  const cards = words.map((meaning, i) => ({
    id: i === 0 ? 'constructor' : 'word' + i, meaning, word: 'word' + i, books: ['a','b'],
    halfLife: null, lastDay: null, dueDay: null
  }));
  const ctx = vm.createContext({data: {activeBook:'a', cards, results:[], events:[], session:null}});
  const run = code => vm.runInContext(code, ctx);
  run(`function byId(id){return data.cards.find(c => c.id === id)}
       function scopedCards(){return data.cards.filter(c => c.books.includes(data.activeBook))}
       function save(){} function render(){} function today(){return 100}
       function goto(r){route=r} function exitPlacementTest(){route='placement'}`);
  run(block('const Memory =', 'const today ='));
  run(block('function completeSession(', 'function setActiveBook('));
  run(block('function upcoming(', 'function probability('));
  run(block('const placementLabels', 'function exitPlacementTest('));
  run(block('function nextPlacement(', 'function placementEntry('));
  return {run, ctx};
}

test('answers use distinct in-book meanings and persist without changing a review record', () => {
  const {run,ctx} = setup(['保持；保留','保持','传达','适应','传达']);
  const snapshot = () => JSON.stringify([ctx.data.cards,ctx.data.events,ctx.data.results]);
  const original = snapshot();
  run('newPlacementQuestion()');
  const choices = run('placementState().prompt.choices.slice()');
  assert.equal(new Set(choices).size, 3);
  assert.ok(choices.includes('constructor'));
  assert.ok(!choices.includes('word1'));
  const prompt = JSON.stringify(run('placementState().prompt'));
  run('data=JSON.parse(JSON.stringify(data)); startPlacement()');
  assert.equal(JSON.stringify(run('placementState().prompt')), prompt);
  run("answerPlacement('choice','not-an-option')");
  assert.equal(run('placementCounts(scopedCards(),placementState()).tested'), 0);
  run("answerPlacement('choice','constructor'); answerPlacement('unknown')");
  assert.equal(run("placedRating(placementState(),'constructor')"), 'known');
  assert.equal(run('placementState().weakOnly'), true);
  assert.equal(run('upcoming().length'), 0);
  assert.equal(snapshot(), original);
  run("newPlacementQuestion(); answerPlacement('choice',placementState().prompt.choices.find(id=>id!=='word1'))");
  assert.equal(run("placedRating(placementState(),'word1')"), 'unknown');
  assert.equal(run('upcoming().map(x=>x.id).join()'),'word1');
  assert.equal(snapshot(), original);
});

test('weak mode parks full-book work and removes words already practiced while it was parked', () => {
  const {run,ctx} = setup();
  run(`data.session={
    eventStart:0, ids:['constructor','word1'], kinds:['new','new'],
    items:[{id:'constructor',kind:'new'},{id:'word1',kind:'new'}], done:[], missed:[], undo:null
  };
  newPlacementQuestion(); answerPlacement('unknown')`);
  assert.equal(ctx.data.session,null);
  assert.equal(run('placementState().parkedSession.items.length'),2);
  run("data.events.push({book:'a',id:'constructor',grade:null,kind:'first'}); byId('constructor').dueDay=101;setPlacementMode(false)");
  assert.equal(ctx.data.session.items.length,1);
  assert.equal(ctx.data.session.items[0].id,'word1');
  run("newPlacementQuestion(); answerPlacement('unsure')");
  assert.equal(run('placementState().weakOnly'), false);
  assert.equal(run("placedRating(placementState(),'word1')"), 'unsure');
  run('setPlacementMode(true)');
  assert.equal(run('upcoming().map(x=>x.id).join()'),'word1');
  run("data.activeBook='b'");
  assert.equal(run('placementCounts(scopedCards(),placementState()).tested'),0);
  assert.equal(run('placementState().weakOnly'),false);
});

test('a one-meaning book reveals before a positive self-rating and allows correction', () => {
  const {run} = setup(['保留']);
  run("newPlacementQuestion();answerPlacement('known')");
  assert.equal(run('placementState().prompt.feedback'),null);
  run("placementState().prompt.revealed=true; answerPlacement('known')");
  assert.equal(run('placementState().prompt.feedback'),'self');
  assert.equal(run("placedRating(placementState(),'constructor')"),'known');
  run("setPlacedRating('constructor','unsure'); nextPlacement()");
  assert.equal(run('placementState().prompt'),null);
  assert.equal(run('placementCounts(scopedCards(),placementState()).tested'),1);
  assert.equal(run('upcoming()[0].id'),'constructor');
});

test('correcting the current weak word to known removes it from the remaining group', () => {
  const {run,ctx} = setup();
  run("newPlacementQuestion();answerPlacement('unsure');newPlacementQuestion();answerPlacement('unknown')");
  run(`data.session={
    eventStart:0, ids:['constructor','word1'], kinds:['new','new'],
    items:[{id:'constructor',kind:'first'},{id:'word1',kind:'new'}], done:[], missed:[],
    trail:[{id:'constructor',kind:'new'}], lookback:1, undo:null
  }; setPlacedRating('constructor','known')`);
  assert.equal(ctx.data.session.lookback,0);
  assert.equal(ctx.data.session.trail.length,0);
  assert.equal(ctx.data.session.items.length,1);
  assert.equal(ctx.data.session.items[0].id,'word1');
});

test('undo cannot bring an already completed and subsequently corrected known word back into weak practice', () => {
  const {run,ctx} = setup();
  run("newPlacementQuestion();answerPlacement('unknown');newPlacementQuestion();answerPlacement('unknown')");
  run(`data.session={
    eventStart:0, ids:['constructor','word1'], kinds:['new','new'], items:[{id:'word1',kind:'first'}],
    done:['constructor'], missed:[], trail:[{id:'constructor',kind:'first'}], lookback:0,
    last:{word:'word0'}, undo:{card:{id:'constructor'},eventLength:0}
  };
  data.events.push({book:'a',id:'constructor',grade:null});
  setPlacedRating('constructor','known')`);
  assert.equal(ctx.data.session.undo,null);
  assert.equal(ctx.data.session.last,null);
});
