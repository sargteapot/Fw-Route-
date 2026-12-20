import test from 'node:test';
import assert from 'node:assert/strict';
import {planJourney,PlanningError,validate} from './planner.mjs';
import worker,{decodePolyline,createProvider,cappedLegSeconds} from './worker.mjs';
const departure=1800000000;
const stop=(id,lon,dwellMinutes=30,rest=false)=>({id,label:id,address:id,lat:0,lon,dwellMinutes,rest});
const input=extra=>({start:{lat:0,lon:0},stops:[stop('a',1)],approved:[],departure,priorWorkMinutes:0,dailyWorkMinutes:0,restMinutes:30,travelMarginPercent:0,suggest:true,...extra});
function provider(candidates=[]) {
  return {
    route:async(a,b)=>({seconds:Math.abs(b.lon-a.lon)*3600,from:a,to:b}),
    via:async(a,c,b)=>({firstSeconds:Math.abs(c.lon-a.lon)*3600,secondSeconds:Math.abs(b.lon-c.lon)*3600}),
    samples:(r,t)=>Array.from({length:Math.floor(t/300)+1},(_,i)=>({lat:0,lon:r.from.lon+Math.sign(r.to.lon-r.from.lon)*i*300/3600})),
    search:async()=>candidates
  };
}
test('arrival and departure include stop work and travel allowance',async()=>{
  const result=await planJourney(input({stops:[stop('a',1),stop('b',2,45)],travelMarginPercent:20}),provider());
  assert.equal(result.events[0].arrival,departure+4320);
  assert.equal(result.events[0].departure,departure+6120);
  assert.equal(result.events[1].arrival,departure+10440);
  assert.equal(result.finish,departure+13140);
});
test('job allowance can trigger a break even when driving alone fits',async()=>{
  const saved={id:'saved',label:'Checked parking',address:'Parking',lat:0,lon:0.75};
  let searches=0;const p=provider();p.search=async()=>{searches++;return [];};
  const result=await planJourney(input({priorWorkMinutes:240,dailyWorkMinutes:240,approved:[saved],stops:[stop('job',1,45)]}),p);
  assert.equal(result.events[0].automaticBreak,true);
  assert.equal(result.events[0].arrival,departure+2700);
  assert.equal(result.events[0].departure,departure+4500);
  assert.equal(result.events[1].arrival,departure+5400);
  assert.equal(result.finish,departure+8100);assert.equal(searches,0);
});
test('suggestions are searched when approved places cannot be reached in time',async()=>{
  const p=provider([{id:'mapped',label:'Mapped HGV parking',lat:0,lon:0.5}]);
  const result=await planJourney(input({priorWorkMinutes:270,dailyWorkMinutes:270,approved:[{label:'Too late',address:'late',lat:0,lon:2}],stops:[stop('a',1,15)]}),p);
  assert.equal(result.events[0].approved,false);assert.equal(result.events[0].label,'Mapped HGV parking');
});
test('no reachable break fails explicitly instead of dropping a stop or resetting clock',async()=>{
  await assert.rejects(planJourney(input({priorWorkMinutes:300,dailyWorkMinutes:300}),provider()),/No checked or mapped truck stop/);
});
test('approved-only mode does not search online suggestions',async()=>{
  const p=provider();p.search=async()=>{throw new Error('must not search');};
  await assert.rejects(planJourney(input({suggest:false,priorWorkMinutes:300,dailyWorkMinutes:300}),p),/No checked/);
});
test('qualifying user-entered rest resets continuous work only',async()=>{
  const result=await planJourney(input({priorWorkMinutes:270,dailyWorkMinutes:270,stops:[stop('rest',1,30,true),stop('job',2,30)]}),provider());
  assert.equal(result.events.length,2);assert.equal(result.dailyWorkMinutes,420);assert.equal(result.finish,departure+10800);
});
test('exact five and a half hour endpoint is permitted, an extra minute needs a break',async()=>{
  assert.equal((await planJourney(input({stops:[stop('a',5,30)]}),provider())).events.length,1);
  await assert.rejects(planJourney(input({stops:[stop('a',5,31)]}),provider()),/No checked/);
});
test('daily work limit is not reset by a half-hour break',async()=>{
  await assert.rejects(planJourney(input({dailyWorkMinutes:750,stops:[stop('a',1,0)]}),provider()),/thirteen hours/);
});
test('duplicate addresses retain separate job IDs',async()=>{
  const r=await planJourney(input({stops:[stop('a',1,15),stop('b',1,15)]}),provider());
  assert.deepEqual(r.events.map(e=>e.id),['a','b']);assert.equal(r.finish,departure+5400);
});
test('invalid work history, short rest and duplicate IDs are rejected',()=>{
  for(const i of [input({priorWorkMinutes:60,dailyWorkMinutes:30}),input({restMinutes:29}),input({stops:[stop('a',0,10,true)]}),input({stops:[stop('a',1),stop('a',2)]})])assert.throws(()=>validate(i),PlanningError);
});
test('invalid route durations never become ETAs',async()=>{
  const p=provider();p.route=async()=>({seconds:NaN});await assert.rejects(planJourney(input(),p),/Invalid road travel time/);
});
test('worker rejects missing authentication and missing provider configuration',async()=>{
  let r=await worker.fetch(new Request('https://test/plan',{method:'POST'}),{});assert.equal(r.status,401);
  r=await worker.fetch(new Request('https://test/plan',{method:'POST',headers:{Authorization:'Bearer test'}}),{APP_TOKEN:'test'});assert.equal(r.status,503);
});
test('health check exposes configuration state without credentials',async()=>{
  const r=await worker.fetch(new Request('https://test/health'),{});assert.equal(r.status,200);assert.equal((await r.json()).planningConfigured,false);
  const ready=await worker.fetch(new Request('https://test/health'),{APP_TOKEN:'private',GOOGLE_MAPS_API_KEY:'secret',PLAN_LIMITER:{}});const body=await ready.text();assert.equal(JSON.parse(body).planningConfigured,true);assert.ok(!body.includes('private')&&!body.includes('secret'));
});
test('known encoded road geometry decodes correctly',()=>{
  assert.deepEqual(decodePolyline('_p~iF~ps|U_ulLnnqC_mqNvxq`@'),[{lat:38.5,lon:-120.2},{lat:40.7,lon:-120.95},{lat:43.252,lon:-126.453}]);
  assert.throws(()=>decodePolyline('_'),/Invalid polyline/);
});
test('parking search keeps only explicit truck-access candidates and displays restrictions',async()=>{
  let requested='';const p=createProvider({},async(url,options)=>{requested=options.body;return Response.json({elements:[
    {id:1,type:'node',lat:0,lon:0,tags:{amenity:'parking',hgv:'yes',maxheight:'3.0'}},
    {id:2,type:'node',lat:0,lon:0,tags:{amenity:'parking',hgv:'no','capacity:hgv':'3'}},
    {id:3,type:'node',lat:0,lon:0,tags:{amenity:'parking',hgv:'yes',access:'private'}},
    {id:4,type:'node',lat:0,lon:0,tags:{amenity:'parking','capacity:hgv':'0'}},
    {id:5,type:'node',lat:0,lon:0,tags:{amenity:'parking',hgv:'yes',parking:'underground'}}
  ]});});
  const candidates=await p.search([{lat:0,lon:0}]);assert.equal(candidates.length,1);assert.match(candidates[0].evidence,/height limit 3.0/);assert.match(decodeURIComponent(requested),/capacity:hgv/);
});
test('ninety kilometre speed cap slows a fast road without speeding up urban sections',()=>{
  const leg={duration:'4800s',distanceMeters:110000,steps:[{staticDuration:'3600s',distanceMeters:100000},{staticDuration:'1200s',distanceMeters:10000}]};
  assert.equal(cappedLegSeconds(leg,90),5200);
  assert.equal(cappedLegSeconds(leg,80),5700);
});
test('traffic delays remain when they are slower than the speed cap',()=>{
  assert.equal(cappedLegSeconds({duration:'7200s',distanceMeters:100000,steps:[{staticDuration:'3600s',distanceMeters:100000}]},90),7200);
});
test('pickup, drop-off and break types survive planning',async()=>{
  const stops=[{...stop('a',0.1,15),type:'pickup'},{...stop('b',0.2,15),type:'dropoff'},{...stop('c',0.3,30,true),type:'break'}];
  const r=await planJourney(input({stops}),provider());assert.deepEqual(r.events.map(e=>e.type),['pickup','dropoff','break']);
  assert.throws(()=>validate(input({stops:[{...stop('a',1),type:'break'}]})),/Check stop types/);
});
test('New Zealand parking uses an Oceania endpoint and falls back on provider failure',async()=>{
  const urls=[];const p=createProvider({},async(url)=>{urls.push(url);if(url.includes('dresel'))return new Response('Temporarily unavailable',{status:503});return Response.json({elements:[]});});
  assert.deepEqual(await p.search([{lat:-43.5,lon:172.6}]),[]);assert.equal(urls.length,2);assert.match(urls[0],/api-oc/);assert.match(urls[1],/private.coffee/);
});
test('approved candidate limit prioritises parking near the break window',async()=>{
  const approved=Array.from({length:10},(_,i)=>({id:'early'+i,label:'Early '+i,address:'Early',lat:0,lon:i/100}));
  approved.push({id:'later',label:'Near break window',address:'Later',lat:0,lon:0.9});
  const r=await planJourney(input({priorWorkMinutes:240,dailyWorkMinutes:240,approved,stops:[stop('a',1,45)]}),provider());
  assert.equal(r.events[0].label,'Near break window');
});
