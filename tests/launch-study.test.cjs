// Exercises the same root route, queue and book-resume functions as the offline WebView.
const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const html = fs.readFileSync(path.join(__dirname, '../docs/word-memory.html'), 'utf8');
const lines = html.split('\n');
function appFunction(name) {
  const start=lines.findIndex(line=>line.startsWith('function '+name+'('));
  assert.notEqual(start,-1,name);
  if(lines[start].endsWith('}'))return lines[start];
  const end=lines.findIndex((line,index)=>index>start && line.startsWith('}'));
  return lines.slice(start,end+1).join('\n');
}
function fixture() {
  const cards=Array.from({length:14},(_,i)=>({id:'word'+i,dueDay:null,lastDay:null,halfLife:null}));
  const ctx=vm.createContext({
    data:{cards,session:null,events:[],activeBook:'ielts'}, weakOnly:false, limit:5, saves:0
  });
  const run=code=>vm.runInContext(code,ctx);
  const start=html.indexOf('const Memory =');
  run(html.slice(start,html.indexOf('\n})();',start)+6));
  run('function today(){return 100} function save(){saves++} function practiceCards(){return weakOnly ? data.cards.slice(0,2) : data.cards} function placementState(){return {}}');
  for(const name of ['upcoming','ensureStudySession','resumeBookSession'])run(appFunction(name));
  return {ctx,run};
}
test('opening the study route starts a due-first group without writing a study event, and reopening preserves its position',()=>{
  const {ctx,run}=fixture();
  Object.assign(ctx.data.cards[7],{dueDay:99,lastDay:98,halfLife:4});
  run('ensureStudySession()');
  assert.equal(ctx.data.session.items[0].id,'word7');
  assert.equal(ctx.data.session.items.length,6);
  assert.equal(ctx.data.events.length,0);
  assert.equal(ctx.saves,1);
  ctx.data.session.revealed=true;
  ctx.data.session.lookback=1;
  const previous=ctx.data.session;
  run('ensureStudySession()');
  assert.equal(ctx.data.session,previous);
  assert.equal(ctx.saves,1);
});
test('completed daily plan stays empty; explicit extra practice respects the current word scope',()=>{
  const {ctx,run}=fixture();
  ctx.data.events=Array.from({length:5},(_,i)=>({day:100,id:'learned'+i,kind:'first',book:'toefl'}));
  run('ensureStudySession()');
  assert.equal(ctx.data.session,null);
  assert.equal(ctx.saves,0);
  ctx.weakOnly=true;
  run('ensureStudySession(true)');
  assert.equal(run('data.session.ids.join()'),'word0,word1');
  assert.equal(ctx.data.session.extraNew,true);
  assert.equal(ctx.data.events.length,5);
});
test('opening several books cannot accidentally add a parked batch of unseen words after the normal daily allowance',()=>{
  const {ctx,run}=fixture();
  run('ensureStudySession()');
  for(let i=0;i<5;i++)ctx.data.events.push({day:100,id:'other'+i,kind:'first',book:'toefl'});
  run('resumeBookSession()');
  assert.equal(ctx.data.session,null);
  assert.equal(ctx.data.events.length,5);
});
