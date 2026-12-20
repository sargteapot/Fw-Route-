export const MAX_WORK=330*60, MIN_REST=30*60, MAX_DAY=13*3600;
export class PlanningError extends Error {}
function integer(value,min,max,label) {
  if(!Number.isSafeInteger(value)||value<min||value>max)throw new PlanningError(`Check ${label}`);
  return value;
}
export function point(value) {
  if(!value||!Number.isFinite(value.lat)||!Number.isFinite(value.lon)||Math.abs(value.lat)>90||Math.abs(value.lon)>180)
    throw new PlanningError('Invalid location');
  return {lat:value.lat,lon:value.lon};
}
export function distance(a,b) {
  const rad=Math.PI/180,x=(b.lat-a.lat)*rad,y=(b.lon-a.lon)*rad;
  const h=Math.sin(x/2)**2+Math.cos(a.lat*rad)*Math.cos(b.lat*rad)*Math.sin(y/2)**2;
  return 6371*2*Math.asin(Math.sqrt(Math.min(1,h)));
}
export function validate(input) {
  if(!input||!Array.isArray(input.stops)||!input.stops.length||input.stops.length>20)
    throw new PlanningError('Use between one and twenty stops per timed plan');
  point(input.start);
  integer(input.departure,0,100000000000,'departure time');
  integer(input.priorWorkMinutes,0,330,'work since last break');
  integer(input.dailyWorkMinutes,input.priorWorkMinutes,780,'daily work');
  integer(input.restMinutes,30,180,'rest duration');
  integer(input.travelMarginPercent,0,100,'travel allowance');
  if(input.maxSpeedKph!==undefined)integer(input.maxSpeedKph,30,130,'vehicle speed cap');
  const ids=new Set();
  for(const s of input.stops) {
    point(s);
    if(typeof s.id!=='string'||!s.id||ids.has(s.id))throw new PlanningError('Stop IDs must be unique');
    ids.add(s.id);
    if(typeof s.label!=='string'||s.label.length>300||typeof s.address!=='string'||s.address.length>500)
      throw new PlanningError('Check stop names and addresses');
    integer(s.dwellMinutes,s.rest?30:0,330,'time at stop');
    if(s.type!==undefined&&(!['pickup','dropoff','break'].includes(s.type)||(s.type==='break')!==!!s.rest))throw new PlanningError('Check stop types');
  }
  if(!Array.isArray(input.approved)||input.approved.length>50)throw new PlanningError('Too many saved truck stops');
  for(const s of input.approved){point(s);if(typeof s.label!=='string'||s.label.length>300||typeof s.address!=='string'||s.address.length>500)throw new PlanningError('Invalid saved truck stop');}
}

/** Providers return road seconds; map coordinates never become invented driving times. */
export async function planJourney(input,provider) {
  validate(input);
  let at=point(input.start), now=input.departure;
  let work=input.priorWorkMinutes*60, daily=input.dailyWorkMinutes*60;
  const factor=1+input.travelMarginPercent/100, events=[];
  const padded=s=>{if(!Number.isFinite(s)||s<0)throw new PlanningError('Invalid road travel time');return Math.ceil(s*factor);};
  const advance=seconds=>{
    if(work+seconds>MAX_WORK)throw new PlanningError('A rest break is required before this work');
    if(daily+seconds>MAX_DAY)throw new PlanningError('This plan exceeds thirteen hours of daily work. Plan an overnight rest.');
    now+=seconds;work+=seconds;daily+=seconds;
  };
  for(const stop of input.stops) {
    let count=0;
    while(true) {
      if(++count>10)throw new PlanningError('Too many breaks needed before one stop. Split this trip.');
      const road=await provider.route(at,point(stop),now), drive=padded(road.seconds);
      const service=stop.rest?0:stop.dwellMinutes*60;
      if(daily+drive+service>MAX_DAY)throw new PlanningError('This plan exceeds thirteen hours of daily work. Plan an overnight rest.');
      if(work+drive+service<=MAX_WORK) {
        advance(drive);const arrival=now;
        if(stop.rest){now+=stop.dwellMinutes*60;work=0;}else advance(service);
        events.push({...stop,type:stop.type||(stop.rest?'break':'dropoff'),arrival,departure:now,automaticBreak:false});at=point(stop);break;
      }
      // Search before the hard deadline with a fifteen-minute planning buffer.
      // Actual routes to each candidate must still fit the hard limit.
      const remaining=MAX_WORK-work;
      const samples=provider.samples(road,Math.max(0,Math.min(road.seconds,(remaining-15*60)/factor)));
      let candidates=input.approved.filter(c=>samples.some(p=>distance(point(c),p)<=25)).map(c=>({...c,approved:true,evidence:'Your approved truck stop. Check current access and available space.'}));
      candidates.sort((a,b)=>Math.min(...samples.map(p=>distance(a,p)))-Math.min(...samples.map(p=>distance(b,p))));
      candidates=candidates.slice(0,6);
      // Approved stops are evaluated first. Search new places only if none fit.
      let selected=await choose(candidates);
      if(!selected&&input.suggest){const suggestions=await provider.search(samples);selected=await choose(suggestions.slice(0,6));}
      if(!selected)throw new PlanningError(`No checked or mapped truck stop could be reached before the break deadline on the way to ${stop.label}. Add an approved stop earlier in the route or start with a rest break.`);
      advance(selected.drive);
      const arrival=now;now+=input.restMinutes*60;work=0;
      const c=selected.candidate;
      events.push({id:'break-'+events.length,type:'break',label:c.label,address:c.address||`${c.lat},${c.lon}`,lat:c.lat,lon:c.lon,arrival,departure:now,automaticBreak:true,approved:!!c.approved,evidence:c.evidence||'Mapped truck parking; transporter access and available space need checking.',sourceUrl:c.sourceUrl||''});
      at=point(c);

      async function choose(list) {
        let best=null;
        for(const candidate of list) {
          point(candidate);
          try {
            const via=await provider.via(at,point(candidate),point(stop),now);
            const to=padded(via.firstSeconds), onward=padded(via.secondSeconds);
            if(to>remaining||work+to>MAX_WORK||daily+to>MAX_DAY)continue;
            // Prevent a zero-progress loop and unreasonable excursions off the route.
            if(to<60&&work<60*60)continue;
            const detour=to+onward-drive;
            if(detour>45*60)continue;
            const score=Math.abs((work+to)-315*60)+Math.max(0,detour)*2;
            if(!best||score<best.score)best={candidate,drive:to,score};
          }catch(e){if(e instanceof PlanningError)throw e;/* An unreachable candidate does not justify inventing a route. */}
        }
        return best;
      }
    }
  }
  return {events,finish:now,dailyWorkMinutes:Math.ceil(daily/60),source:'Google Maps',travelMarginPercent:input.travelMarginPercent};
}
