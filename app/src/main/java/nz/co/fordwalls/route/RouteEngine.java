package nz.co.fordwalls.route;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Adapted from FW Collections LiveRoute: nearest next stop using great-circle distance. */
public final class RouteEngine {
    public record Point(double lat, double lon) {
        public Point {
            if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat)>90 || Math.abs(lon)>180)
                throw new IllegalArgumentException("Invalid coordinates");
        }
        public String coordinates() { return lat + "," + lon; }
    }
    public record Stop(String id, String label, String address, Point point) {
        public Stop {
            if (id==null || id.isBlank() || address==null || address.isBlank()) throw new IllegalArgumentException("Address required");
            if (address.indexOf('|')>=0) throw new IllegalArgumentException("Remove the | character from the address");
        }
        public String title() { return label==null || label.isBlank() ? address : label; }
        public String mapsLocation() { return point==null?address:point.coordinates(); }
    }
    public record Section(String origin, List<Stop> stops, String url) {}
    public static double distance(Point a, Point b) {
        double x=Math.toRadians(b.lat-a.lat), y=Math.toRadians(b.lon-a.lon);
        double h=Math.pow(Math.sin(x/2),2)+Math.cos(Math.toRadians(a.lat))*Math.cos(Math.toRadians(b.lat))*Math.pow(Math.sin(y/2),2);
        return 6371*2*Math.asin(Math.sqrt(Math.min(1,h)));
    }
    public static List<Stop> organise(List<Stop> input, Point start, boolean keepLast) {
        Objects.requireNonNull(start);
        for (Stop s:input) if(s.point==null) throw new IllegalArgumentException("Every stop must have a confirmed location");
        List<Stop> remaining=new ArrayList<>(input), result=new ArrayList<>();
        Stop last=keepLast && !remaining.isEmpty()?remaining.remove(remaining.size()-1):null;
        Point at=start;
        while(!remaining.isEmpty()) {
            int best=0; double closest=Double.POSITIVE_INFINITY;
            for(int i=0;i<remaining.size();i++) {
                double d=distance(at,remaining.get(i).point);
                if(d<closest) { closest=d; best=i; }
            }
            Stop next=remaining.remove(best);result.add(next);at=next.point;
        }
        if(last!=null) result.add(last);
        return result;
    }
    private static String encode(String value) {
        try { return URLEncoder.encode(value,StandardCharsets.UTF_8.name()); }
        catch(java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }
    private static String url(String origin,List<Stop> stops) {
        String result="https://www.google.com/maps/dir/?api=1&travelmode=driving";
        if(origin!=null && !origin.isBlank()) result+="&origin="+encode(origin);
        result+="&destination="+encode(stops.get(stops.size()-1).mapsLocation());
        if(stops.size()>1) {
            List<String> waypoints=new ArrayList<>();
            for(int i=0;i<stops.size()-1;i++) waypoints.add(stops.get(i).mapsLocation());
            result+="&waypoints="+encode(String.join("|",waypoints));
        }
        return result;
    }
    /** Four destinations per section work with the documented mobile browser waypoint limit. */
    public static List<Section> sections(List<Stop> stops,String origin) {
        List<Section> result=new ArrayList<>();int offset=0;String from=origin;
        while(offset<stops.size()) {
            int end=Math.min(offset+4,stops.size());
            while(end>offset && url(from,stops.subList(offset,end)).length()>2048) end--;
            if(end==offset) throw new IllegalArgumentException("An address is too long for Google Maps. Shorten it and try again.");
            List<Stop> part=List.copyOf(stops.subList(offset,end));
            result.add(new Section(from,part,url(from,part)));
            from=part.get(part.size()-1).mapsLocation();offset=end;
        }
        return result;
    }
}
