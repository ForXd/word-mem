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
  run('Math.random = () => 0');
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
  assert.equal(run('placementState().weakOnly'), false);
  assert.equal(snapshot(), original);
  const second = run('newPlacementQuestion().id');
  run("answerPlacement('choice',placementState().prompt.choices.find(id=>id!==placementState().prompt.id))");
  assert.equal(run('placedRating(placementState(),placementState().prompt.id)'), 'unknown');
  assert.equal(run('placementState().weakOnly'),false);
  run("setPracticeScope('weak')");
  assert.equal(run('upcoming().map(x=>x.id).join()'),second);
  assert.equal(snapshot(), original);
});

test('weak mode parks full-book work and removes words already practiced while it was parked', () => {
  const {run,ctx} = setup();
  run(`data.session={
    eventStart:0, ids:['constructor','word1'], kinds:['new','new'],
    items:[{id:'constructor',kind:'new'},{id:'word1',kind:'new'}], done:[], missed:[], undo:null
  };
  newPlacementQuestion(); answerPlacement('unknown')`);
  assert.equal(ctx.data.session.items.length,2);
  run("setPracticeScope('weak')");
  assert.equal(ctx.data.session,null);
  assert.equal(run('placementState().parkedModes.full.items.length'),2);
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
  run("newPlacementQuestion();answerPlacement('unsure');newPlacementQuestion();answerPlacement('unknown');setPracticeScope('weak')");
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
  run("newPlacementQuestion();answerPlacement('unknown');newPlacementQuestion();answerPlacement('unknown');setPracticeScope('weak')");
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

test('a 4,000-word book ends at twelve answers and the next optional round samples other words', () => {
  const {run}=setup(Array.from({length:4000},(_,i)=>'释义'+i));
  run('startPlacement()');
  const initial=[];
  for(let i=0;i<12;i++){
    const id=run('placementState().prompt.id');
    initial.push(id);
    const slice=Math.floor((id==='constructor'?0:Number(id.slice(4)))/1000);
    if(slice===2)run("answerPlacement('unsure')");
    else run("answerPlacement('choice',placementState().prompt.id)");
    if(i===5){
      const before=JSON.stringify(run('placementState().prompt'));
      run('data=JSON.parse(JSON.stringify(data)); startPlacement()');
      assert.equal(JSON.stringify(run('placementState().prompt')),before);
    }
    run('nextPlacement()');
  }
  assert.equal(run('route'),'placement');
  assert.equal(run('placementState().round.finished'),true);
  assert.equal(run('placementState().round.limit'),12);
  assert.equal(run('placementState().prompt'),null);
  assert.equal(new Set(initial).size,12);
  const bands=run('placementBands(scopedCards(),placementState(),placementState().round)');
  assert.ok(bands.every(b=>b.asked>=2));
  assert.ok(bands[2].asked>bands[0].asked);
  assert.equal(run('placementCounts(scopedCards(),placementState()).tested'),12);
  run('startPlacement()');
  assert.equal(run('placementState().round.finished'),false);
  assert.equal(run('placementState().round.ids.length'),1);
  assert.ok(!initial.includes(run('placementState().prompt.id')));
});

test('recommended practice includes unseen words, skips measured known words and keeps due reviews first', () => {
  const {run}=setup(Array.from({length:80},(_,i)=>'义项'+i));
  run("newPlacementQuestion(); answerPlacement('choice',placementState().prompt.id);nextPlacement();answerPlacement('unknown')");
  const weak=run('placementState().prompt.id');
  assert.equal(weak,'word20');
  run("byId('word78').dueDay=99; byId('word78').lastDay=96; byId('word78').halfLife=2; setPracticeScope('suggested')");
  const queue=run('upcoming()');
  assert.equal(queue[0].id,'word78');
  assert.ok(queue.some(x=>x.id===weak));
  assert.ok(queue.some(x=>x.id==='word21'));
  assert.ok(!queue.some(x=>x.id==='constructor'));
  assert.equal(run('placedRating(placementState(),"word21")'),null);
  assert.equal(run('placementCounts(scopedCards(),placementState()).tested'),2);
  run("setPracticeScope('weak')");
  assert.equal(run('upcoming().map(item=>item.id).join()'),weak);
});

test('a legacy unanswered question keeps choices and becomes the first of a bounded round', () => {
  const {run}=setup(Array.from({length:26},(_,i)=>'义'+i));
  run(`data.placements={a:{ratings:{constructor:'known',word1:'unknown'},weakOnly:true,
    parkedSession:{ids:['word3'],items:[{id:'word3',kind:'new'}],kinds:['new'],done:[],missed:[]},
    prompt:{id:'word2',choices:['word5','word2','word3'],retest:false,revealed:false,feedback:null}}}`);
  run('startPlacement()');
  assert.equal(run('placementState().round.ids.join()'),'word2');
  assert.equal(run('placementState().round.limit'),12);
  assert.equal(run('placementState().prompt.choices.join()'),'word5,word2,word3');
  run("answerPlacement('choice','word2');nextPlacement();");
  assert.equal(run('placementState().round.ids.length'),2);
  run("setPracticeScope('suggested');setPracticeScope('full')");
  assert.equal(run('data.session.items[0].id'),'word3');
  assert.equal(run('placementCounts(scopedCards(),placementState()).tested'),3);
});

test('a passing round leaves the learner able to practice new words while a short book stops at its true size', () => {
  const {run}=setup(Array.from({length:17},(_,i)=>'义'+i));
  run("startPlacement();for(let i=0;i<12;i++){answerPlacement('choice',placementState().prompt.id);nextPlacement()}");
  assert.equal(run('placementState().weakOnly'),false);
  run("setPracticeScope('suggested')");
  assert.equal(run('upcoming().length'),5);
  assert.ok(run('upcoming().every(item=>!placedRating(placementState(),item.id))'));
  run('startPlacement()');
  assert.equal(run('placementState().round.limit'),5);
  run("for(let i=0;i<5;i++){answerPlacement('choice',placementState().prompt.id);nextPlacement()}");
  assert.equal(run('placementCounts(scopedCards(),placementState()).tested'),17);
  assert.equal(run('upcoming().length'),0);
  run("setPracticeScope('full')");
  assert.ok(run('upcoming().length')>0);
});

test('leaving after the first correct or missed answer opens the same study group after restart', () => {
  for(const kind of ['correct','unknown','unsure']){
    const {run}=setup();
    run(`data.session={ids:['word1'],items:[{id:'word1',kind:'first'}],kinds:['new'],done:[],missed:[],revealed:true}`);
    const original=JSON.stringify(run('data.session'));
    run('startPlacement()');
    run(kind==='correct'?"answerPlacement('choice',placementState().prompt.id)":'answerPlacement('+JSON.stringify(kind)+')');
    run('data=JSON.parse(JSON.stringify(data));restoreLegacyPlacementScope()');
    assert.equal(run('practiceScope()'),'full');
    assert.equal(JSON.stringify(run('data.session')),original);
    assert.ok(run('upcoming().length')>0);
  }
});

test('only the implicit empty weak scope of 1.2 restores the old full-book group', () => {
  for(const [scopeChosen,rating,expected] of [[false,'known','full'],[true,'known','weak'],[false,'unknown','weak']]){
    const {run}=setup();
    run(`data.placements={a:{weakOnly:true,scopeChosen:${scopeChosen},ratings:{word3:'${rating}'},
      parkedSession:{items:[{id:'word2',kind:'new'}],ids:['word2'],kinds:['new'],done:[],missed:[]}}}`);
    run('restoreLegacyPlacementScope();restoreLegacyPlacementScope()');
    assert.equal(run('practiceScope()'),expected);
    if(expected==='full')assert.equal(run('data.session.items[0].id'),'word2');
  }
});
