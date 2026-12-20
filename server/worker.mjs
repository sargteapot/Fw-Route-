import {planJourney,PlanningError,distance} from './planner.mjs';

const json=(body,status=200)=>new Response(JSON.stringify(body),{status,headers:{'Content-Type':'application/json','Cache-Control':'no-store'}});
const seconds=s=>{if(typeof s!=='string'||!/^\d+(\.\d+)?s$/.test(s))throw new Error('Invalid route duration');return Number(s.slice(0,-1));};
const waypoint=p=>({location:{latLng:{latitude:p.lat,longitude:p.lon}}});

export function decodePolyline(encoded) {
  let i=0,lat=0,lon=0;const result=[];
  function read(){let shift=0,value=0,b;do{if(i>=encoded.length||shift>30)throw new Error('Invalid polyline');b=encoded.charCodeAt(i++)-63;value|=(b&31)<<shift;shift+=5;}while(b>=32);return value&1?~(value>>1):value>>1;}
  while(i<encoded.length){lat+=read();lon+=read();result.push({lat:lat/1e5,lon:lon/1e5});}return result;
}
async function boundedJson(response,max=5_000_000) {
  if(!response.ok)throw new Error('Online mapping service unavailable');
  const reader=response.body.getReader();const chunks=[];let size=0;
  try{while(true){const {done,value}=await reader.read();if(done)break;size+=value.length;if(size>max)throw new Error('Mapping response too large');chunks.push(value);}}finally{reader.releaseLock();}
  const all=new Uint8Array(size);let offset=0;for(const chunk of chunks){all.set(chunk,offset);offset+=chunk.length;}return JSON.parse(new TextDecoder().decode(all));
}

export function cappedLegSeconds(leg,maxSpeedKph=90) {
  const duration=seconds(leg.duration),steps=leg.steps||[];
  const totalStatic=steps.reduce((sum,s)=>sum+seconds(s.staticDuration),0);
  if(!steps.length)return Math.max(duration,Math.ceil((leg.distanceMeters||0)/(maxSpeedKph/3.6)));
  const factor=totalStatic?duration/totalStatic:1;
  return Math.ceil(steps.reduce((sum,s)=>sum+Math.max(seconds(s.staticDuration)*factor,(s.distanceMeters||0)/(maxSpeedKph/3.6)),0));
}
export function createProvider(env,fetcher=fetch,maxSpeedKph=90) {
  let calls=0;
  async function compute(points,departure) {
    if(++calls>40)throw new PlanningError('This plan needs too many online requests. Split the trip or add approved stops.');
    const body={origin:waypoint(points[0]),destination:waypoint(points.at(-1)),travelMode:'DRIVE',routingPreference:'TRAFFIC_AWARE',departureTime:new Date(Math.max(departure,Math.floor(Date.now()/1000))*1000).toISOString(),languageCode:'en-NZ',units:'METRIC',routeModifiers:{avoidFerries:true}};
    if(points.length>2)body.intermediates=points.slice(1,-1).map(waypoint);
    const response=await fetcher('https://routes.googleapis.com/directions/v2:computeRoutes',{method:'POST',headers:{'Content-Type':'application/json','X-Goog-Api-Key':env.GOOGLE_MAPS_API_KEY,'X-Goog-FieldMask':'routes.duration,routes.legs.duration,routes.legs.distanceMeters,routes.legs.steps.distanceMeters,routes.legs.steps.staticDuration,routes.legs.steps.polyline.encodedPolyline,routes.legs.steps.startLocation,routes.legs.steps.endLocation'},body:JSON.stringify(body),signal:AbortSignal.timeout(20000)});
    const result=await boundedJson(response);if(!result.routes?.length)throw new Error('No road route found');
    return result.routes[0];
  }
  return {
    async route(from,to,departure){const route=await compute([from,to],departure);return {seconds:route.legs.reduce((sum,l)=>sum+cappedLegSeconds(l,maxSpeedKph),0),steps:route.legs.flatMap(l=>l.steps||[]),from,to};},
    async via(from,stop,to,departure){const route=await compute([from,stop,to],departure);if(route.legs.length!==2)throw new Error('Incomplete candidate route');return {firstSeconds:cappedLegSeconds(route.legs[0],maxSpeedKph),secondSeconds:cappedLegSeconds(route.legs[1],maxSpeedKph)};},
    samples(road,target) {
      const staticTotal=road.steps.reduce((sum,s)=>sum+seconds(s.staticDuration),0);
      const points=[];let passed=0;
      for(const s of road.steps) {
        const duration=seconds(s.staticDuration)*(staticTotal?road.seconds/staticTotal:1);
        const line=decodePolyline(s.polyline?.encodedPolyline||'');
        if(line.length) {
          const lengths=line.slice(1).map((p,i)=>distance(line[i],p));const total=lengths.reduce((a,b)=>a+b,0);let walked=0;
          for(let i=0;i<line.length;i++){if(i)walked+=lengths[i-1];points.push({p:line[i],t:passed+(total?walked/total:0)*duration});}
        }
        passed+=duration;
      }
      if(!points.length)points.push({p:road.from,t:0},{p:road.to,t:road.seconds});
      const times=[];for(let t=0;t<target;t+=300)times.push(t);times.push(target);
      return times.map(desired=>points.reduce((best,p)=>Math.abs(p.t-desired)<Math.abs(best.t-desired)?p:best).p);
    },
    async search(samples) {
      // Search only explicit HGV parking, not arbitrary petrol stations or roadside pins.
      const centers=samples.filter((p,i)=>samples.findIndex(q=>distance(p,q)<1)===i);
      const around=`(around:6000,${centers.flatMap(p=>[p.lat,p.lon]).join(',')})`;
      const query=`[out:json][timeout:20];(nwr${around}[amenity=parking][hgv~"^(yes|designated)$"];nwr${around}[amenity=parking]["capacity:hgv"];nwr${around}[highway=rest_area][hgv~"^(yes|designated)$"];nwr${around}[highway=rest_area]["capacity:hgv"];);out center tags 200;`;
      const endpoints=['https://overpass.private.coffee/api/interpreter'];
      if(centers.every(p=>p.lat>=-60&&p.lat<=10&&p.lon>=110&&p.lon<=180))endpoints.unshift('https://ovp.dresel.systems/api-oc/interpreter');
      let result;
      for(const endpoint of endpoints){try{
        const data=await boundedJson(await fetcher(endpoint,{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded','User-Agent':'FW-Route/0.1 (+https://github.com/sargteapot/Fw-Route-)'},body:'data='+encodeURIComponent(query),signal:AbortSignal.timeout(25000)}),2_000_000);
        if(data.remark||!Array.isArray(data.elements))throw new Error('Truck parking lookup incomplete');result=data;break;
      }catch(e){if(endpoint===endpoints.at(-1))throw e;}}
      return (result.elements||[]).filter(e=>{
        const t=e.tags||{};return !['no','private'].includes(t.access)&&!['no','private'].includes(t.hgv)&&!['underground','multi-storey'].includes(t.parking)&&(t.hgv==='yes'||t.hgv==='designated'||Number(t['capacity:hgv'])>0);
      }).map(e=>{const t=e.tags,p=e.center||e;return {id:`osm-${e.type}-${e.id}`,label:t.name||'Mapped truck parking',address:`${p.lat},${p.lon}`,lat:p.lat,lon:p.lon,approved:false,evidence:`OpenStreetMap: ${t.hgv?'HGV access '+t.hgv:''}${t['capacity:hgv']?'; HGV spaces '+t['capacity:hgv']:''}${t.maxheight?'; height limit '+t.maxheight:''}${t.maxlength?'; length limit '+t.maxlength:''}. Check transporter clearance, entrance and available space.`,sourceUrl:`https://www.openstreetmap.org/${e.type}/${e.id}`};}).filter(c=>Number.isFinite(c.lat)&&Number.isFinite(c.lon)).sort((a,b)=>distance(a,samples.at(-1))-distance(b,samples.at(-1)));
    }
  };
}

export default {
  async fetch(request,env) {
    const url=new URL(request.url);
    if(url.pathname==='/health'&&request.method==='GET')return json({ok:true,service:'FW Route',version:'0.1.1',planningConfigured:!!(env.GOOGLE_MAPS_API_KEY&&env.APP_TOKEN&&env.PLAN_LIMITER)});
    if(url.pathname!=='/plan'||request.method!=='POST')return json({error:'Not found'},404);
    if(!env.APP_TOKEN||request.headers.get('Authorization')!=='Bearer '+env.APP_TOKEN)return json({error:'Access denied'},401);
    if(!env.GOOGLE_MAPS_API_KEY)return json({error:'Road-time service has not been configured'},503);
    if(!env.PLAN_LIMITER)return json({error:'Planning rate limit has not been configured'},503);
    const limit=await env.PLAN_LIMITER.limit({key:'private-app'});
    if(!limit.success)return json({error:'Too many planning requests. Try again shortly.'},429);
    if(Number(request.headers.get('Content-Length'))>100000)return json({error:'Request too large'},413);
    try {
      const input=await boundedJson(new Response(request.body),100000);
      const result=await planJourney(input,createProvider(env,fetch,input.maxSpeedKph||90));return json(result);
    }catch(e){return json({error:e instanceof PlanningError?e.message:'Could not calculate road times or find suitable break parking. Retry or add approved truck stops.'},e instanceof PlanningError?422:502);}
  }
};
