package nz.co.fordwalls.route;
import java.util.*;
import static nz.co.fordwalls.route.RouteEngine.*;
public class RouteEngineTest {
    static void check(boolean b,String message){if(!b)throw new AssertionError(message);}
    public static void main(String[] args){
        List<Stop> stops=new ArrayList<>();for(int i=0;i<23;i++)stops.add(new Stop("id"+i,"label"+i,"Address "+i+", New Zealand",new Point(-40,170+i/100.0)));
        List<Section> parts=sections(stops,"");List<Stop> flattened=new ArrayList<>();for(Section p:parts){check(p.stops().size()<=4,"mobile waypoint limit");check(p.url().length()<=2048,"URL limit");flattened.addAll(p.stops());}
        check(flattened.equals(stops),"No missing or duplicated stops");check(parts.get(1).origin().equals(stops.get(3).mapsLocation()),"Section handoff");check(!parts.get(0).url().contains("&origin="),"GPS start inferred by Maps");
        List<Stop> original=new ArrayList<>(stops);List<Stop> ordered=organise(stops,new Point(-40,170.2),true);check(stops.equals(original),"Ordering must not mutate input");check(ordered.get(ordered.size()-1).id().equals("id22"),"Pinned final stop");check(new HashSet<>(ordered).size()==stops.size(),"Preserve every stop");
        Stop special=new Stop("s","","A & B #1, Montréal",null);String url=sections(List.of(special),"Start & Co").get(0).url();check(url.contains("%26")&&url.contains("%23")&&url.contains("%C3%A9"),"URL encoding");
        String longAddress="Ā".repeat(100);List<Stop> longStops=List.of(new Stop("w","",longAddress,null),new Stop("x","",longAddress,null),new Stop("y","",longAddress,null),new Stop("z","",longAddress,null));check(sections(longStops,"").size()==2,"Split encoded length, not just stop count");
        boolean failed=false;try{sections(List.of(new Stop("x","","Ā".repeat(400),null)),"");}catch(IllegalArgumentException e){failed=true;}check(failed,"Do not truncate oversized addresses");
        failed=false;try{organise(List.of(special),new Point(0,0),false);}catch(IllegalArgumentException e){failed=true;}check(failed,"Unlocated stops never dropped");
        JourneyClock clock=new JourneyClock(1000,300*60,300*60);clock.work(30*60);failed=false;try{clock.work(1);}catch(IllegalArgumentException e){failed=true;}check(failed,"Work threshold");clock.rest(30*60);check(clock.continuousWork()==0&&clock.time()==4600,"Rest includes elapsed time");
        System.out.println("Route and work-clock checks passed");
    }
}
