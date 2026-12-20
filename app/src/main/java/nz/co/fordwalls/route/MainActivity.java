package nz.co.fordwalls.route;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import org.json.*;
import java.net.*;
import java.io.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static nz.co.fordwalls.route.RouteEngine.*;

public class MainActivity extends Activity {
    private static final int FG=0xfff2f6fc, MUTED=0xffa4b4c5, PANEL=0xff111d29, BLUE=0xff73beff;
    private final ArrayList<Stop> stops=new ArrayList<>(), approved=new ArrayList<>();
    private final Map<String,Integer> delays=new HashMap<>();
    private final Map<String,String> stopTypes=new HashMap<>();
    private final Set<String> restStops=new HashSet<>();
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private LinearLayout body;
    private Button routeButton;
    private boolean busy, destroyed, formOpen;
    private int defaultDelay=30, priorWork, dailyWork, restMinutes=30, travelMargin=15;
    private int maxSpeedKph=90;
    private String startAddress="", server="", token="", status="";
    private boolean suggest=true;
    private long departure;
    private long shiftStart;
    private Bundle restoredEntry;
    private EditText activeLabel, activeAddress, activeMinutes;
    private Spinner activeType;
    private JSONObject plan;
    private LocationManager locationManager;
    private LocationListener locationListener;
    private Consumer<Point> pendingLocation;
    private AlertDialog entryDialog;
    private String editId;
    private boolean editApproved;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=getSharedPreferences("route",MODE_PRIVATE);
        locationManager=(LocationManager)getSystemService(LOCATION_SERVICE);
        load();
        if(state!=null){departure=state.getLong("departure",departure);shiftStart=state.getLong("shiftStart",shiftStart);try{String value=state.getString("plan");if(value!=null)plan=new JSONObject(value);}catch(Exception ignored){}}
        screen();
        if(state!=null&&state.getBoolean("entry")) {
            restoredEntry=state;
            editId=state.getString("editId");editApproved=state.getBoolean("editApproved");
            handler.post(()->addressDialog(editId,editApproved));
        }
    }
    private void load() {
        defaultDelay=prefs.getInt("defaultDelay",30);priorWork=prefs.getInt("priorWork",0);
        dailyWork=prefs.getInt("dailyWork",0);restMinutes=prefs.getInt("restMinutes",30);
        travelMargin=prefs.getInt("margin",15);startAddress=prefs.getString("start","");
        maxSpeedKph=prefs.getInt("maxSpeedKph",90);
        server=prefs.getString("server","");token=prefs.getString("token","");suggest=prefs.getBoolean("suggest",true);
        departure=System.currentTimeMillis()/1000;
        shiftStart=prefs.getLong("shiftStart",0);
        readStops(prefs.getString("stops","[]"),stops,false);readStops(prefs.getString("approved","[]"),approved,true);
    }
    private void readStops(String value,List<Stop> target,boolean saved) {
        try { JSONArray a=new JSONArray(value);for(int i=0;i<a.length();i++) {
            JSONObject o=a.getJSONObject(i);Point p=null;
            if(saved&&o.has("lat")&&o.has("lon"))p=new Point(o.getDouble("lat"),o.getDouble("lon"));
            Stop s=new Stop(o.getString("id"),o.optString("label"),o.getString("address"),p);target.add(s);
            if(!saved){delays.put(s.id(),o.optInt("delay",defaultDelay));String type=o.optString("type",o.optBoolean("rest")?"break":"dropoff");stopTypes.put(s.id(),type);if(type.equals("break"))restStops.add(s.id());}
        }} catch(Exception e) { status="Some saved addresses could not be loaded."; }
    }
    private JSONArray encodeStops(List<Stop> source,boolean saved) {
        JSONArray a=new JSONArray();for(Stop s:source)try {
            JSONObject o=new JSONObject().put("id",s.id()).put("label",s.label()).put("address",s.address());
            if(saved&&s.point()!=null)o.put("lat",s.point().lat()).put("lon",s.point().lon());
            if(!saved)o.put("delay",delay(s)).put("rest",restStops.contains(s.id())).put("type",type(s));a.put(o);
        }catch(JSONException ignored){}return a;
    }
    private void save(){prefs.edit().putString("stops",encodeStops(stops,false).toString()).putString("approved",encodeStops(approved,true).toString()).apply();}
    private int delay(Stop s){return delays.getOrDefault(s.id(),defaultDelay);}
    private String type(Stop s){return stopTypes.getOrDefault(s.id(),restStops.contains(s.id())?"break":"dropoff");}
    private String typeLabel(String value){return value.equals("pickup")?"Pickup":value.equals("break")?"Break":"Drop-off";}
    private void changed(){plan=null;status="";save();screen();}
    private int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(16));return d;}
    private TextView text(LinearLayout parent,String value,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setPadding(0,dp(5),0,dp(5));if(bold)t.setTypeface(null,Typeface.BOLD);parent.addView(t);return t;}
    private LinearLayout column(){LinearLayout c=new LinearLayout(this);c.setOrientation(LinearLayout.VERTICAL);return c;}
    private LinearLayout row(LinearLayout parent){LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);parent.addView(r,new LinearLayout.LayoutParams(-1,-2));return r;}
    private LinearLayout card(LinearLayout parent){LinearLayout c=column();c.setPadding(dp(16),dp(12),dp(16),dp(12));c.setBackground(shape(PANEL));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(12);parent.addView(c,p);return c;}
    private Button button(LinearLayout parent,String title,boolean primary,Runnable action){Button b=new Button(this);b.setText(title);b.setAllCaps(false);b.setTextSize(16);b.setMinHeight(dp(50));b.setTextColor(primary?Color.BLACK:FG);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(primary?BLUE:0xff233447));b.setOnClickListener(v->{if(!busy)action.run();});b.setEnabled(!busy);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(6);parent.addView(b,p);return b;}
    private Button small(LinearLayout parent,String title,Runnable action){Button b=button(parent,title,false,action);b.setTextSize(14);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.setMargins(dp(2),0,dp(2),0);b.setLayoutParams(p);return b;}
    private EditText input(LinearLayout parent,String hint,String value,boolean numeric){EditText e=new EditText(this);e.setTextColor(FG);e.setHintTextColor(MUTED);e.setTextSize(16);e.setHint(hint);e.setText(value);e.setSelectAllOnFocus(false);e.setInputType(numeric?android.text.InputType.TYPE_CLASS_NUMBER:android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);e.setPadding(dp(10),dp(10),dp(10),dp(10));e.setBackgroundTintList(android.content.res.ColorStateList.valueOf(BLUE));parent.addView(e,new LinearLayout.LayoutParams(-1,-2));return e;}
    private void toast(String value){Toast.makeText(this,value,Toast.LENGTH_LONG).show();}
    private String time(long seconds){return Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE d MMM, h:mm a",Locale.UK));}
    private void screen() {
        if(destroyed)return;
        LinearLayout root=column();root.setBackgroundColor(Color.BLACK);
        if(Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets i=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());v.setPadding(i.left,i.top,i.right,i.bottom);return insets;});
        if(Build.VERSION.SDK_INT<30)root.setFitsSystemWindows(true);
        LinearLayout header=column();header.setPadding(dp(20),dp(12),dp(20),dp(6));root.addView(header);
        text(header,"FW Route",30,FG,true);text(header,"Your stops. Your order.",15,MUTED,false);
        TextView shift=text(header,shiftStart==0?"Shift start · tap to set":"Shift started · "+time(shiftStart),14,BLUE,true);shift.setOnClickListener(v->{if(!busy)shiftDialog();});
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        body=column();body.setPadding(dp(16),0,dp(16),dp(12));scroll.addView(body);
        LinearLayout start=card(body);text(start,"START",12,BLUE,true);text(start,startAddress.isEmpty()?"Current location":startAddress,17,FG,true);
        text(start,"Departure: "+time(departure),14,MUTED,false);
        text(start,"Vehicle speed cap · "+maxSpeedKph+" km/h",14,BLUE,true);
        LinearLayout startActions=row(start);small(startActions,"Change start",this::startDialog);small(startActions,"Trip settings",this::settingsDialog);
        button(body,"Add addresses",true,()->addressDialog(null,false));
        LinearLayout actions=row(body);Button auto=small(actions,"Auto organise",this::autoOrganise);auto.setEnabled(!busy&&stops.size()>1);small(actions,"Saved truck stops",this::approvedDialog);
        text(body,"Hold a stop to drag it, or use the arrows.",13,MUTED,false);
        if(!status.isEmpty())text(body,status,15,0xffffcf88,true);
        if(stops.isEmpty()){LinearLayout empty=card(body);text(empty,"Where are you heading?",22,FG,true);text(empty,"Add an address, tap Next for another, then Done when your list is ready.",16,MUTED,false);}
        for(int i=0;i<stops.size();i++) {
            final int index=i;Stop s=stops.get(i);LinearLayout c=card(body);
            text(c,(i+1)+"  "+s.title(),19,FG,true);if(!s.title().equals(s.address()))text(c,s.address(),15,MUTED,false);
            text(c,typeLabel(type(s))+" · "+delay(s)+" min",14,BLUE,true);
            JSONObject eta=eventFor(s.id());if(eta!=null)text(c,"Arrive "+time(eta.optLong("arrival"))+"\nLeave "+time(eta.optLong("departure")),15,FG,false);
            LinearLayout r=row(c);small(r,"Edit",()->addressDialog(s.id(),false));Button up=small(r,"↑",()->{Collections.swap(stops,index,index-1);changed();});up.setContentDescription("Move "+s.title()+" up");up.setEnabled(!busy&&index>0);Button down=small(r,"↓",()->{Collections.swap(stops,index,index+1);changed();});down.setContentDescription("Move "+s.title()+" down");down.setEnabled(!busy&&index<stops.size()-1);small(r,"Remove",()->new AlertDialog.Builder(this).setTitle("Remove this stop?").setMessage(s.title()).setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,w)->{stops.remove(s);delays.remove(s.id());restStops.remove(s.id());changed();}).show());
            c.setOnLongClickListener(v->{if(busy)return false;v.startDragAndDrop(ClipData.newPlainText("stop",s.id()),new View.DragShadowBuilder(v),s.id(),0);return true;});
            c.setOnDragListener((v,event)->{if(busy)return false;switch(event.getAction()){case DragEvent.ACTION_DRAG_STARTED:return event.getLocalState() instanceof String;case DragEvent.ACTION_DROP:String id=(String)event.getLocalState();int from=-1;for(int j=0;j<stops.size();j++)if(stops.get(j).id().equals(id))from=j;if(from>=0&&from!=index){Stop moved=stops.remove(from);stops.add(index,moved);changed();}return true;default:return true;}});
        }
        if(!stops.isEmpty()) {
            LinearLayout eta=card(body);text(eta,"Arrival times & breaks",20,FG,true);
            text(eta,"Includes stop allowances and rest breaks. Existing work counts towards the next break.",14,MUTED,false);
            if(server.isEmpty()){text(eta,"Online planning needs to be connected before road estimates and automatic break locations are available.",14,0xffffcf88,false);button(eta,"Connect online planning",false,this::connectionDialog);}
            else button(eta,busy?"Planning…":"Estimate times & find breaks",true,this::estimate);
            if(plan!=null){JSONArray events=plan.optJSONArray("events");for(int i=0;events!=null&&i<events.length();i++){JSONObject e=events.optJSONObject(i);if(e!=null&&e.optBoolean("automaticBreak")){text(eta,"Rest · "+e.optString("label")+"\n"+time(e.optLong("arrival"))+" – "+time(e.optLong("departure")),16,BLUE,true);}}text(eta,"Finish: "+time(plan.optLong("finish")),16,FG,true);TextView attribution=text(eta,"Parking data © OpenStreetMap contributors\nhttps://www.openstreetmap.org/copyright",12,MUTED,false);android.text.util.Linkify.addLinks(attribution,android.text.util.Linkify.WEB_URLS);text(eta,"Google Maps road estimates; no truck height, weight or length restrictions. Review access and actual conditions. Planning aid, not a logbook.",13,MUTED,false);}
        }
        LinearLayout footer=column();footer.setPadding(dp(16),dp(5),dp(16),dp(8));root.addView(footer);routeButton=button(footer,"Route in Google Maps",true,this::openRoute);routeButton.setEnabled(!busy&&!stops.isEmpty());setContentView(root);root.requestApplyInsets();
    }
    private JSONObject eventFor(String id){if(plan==null)return null;JSONArray a=plan.optJSONArray("events");for(int i=0;a!=null&&i<a.length();i++){JSONObject e=a.optJSONObject(i);if(e!=null&&id.equals(e.optString("id")))return e;}return null;}
    private Stop find(String id,List<Stop> source){for(Stop s:source)if(s.id().equals(id))return s;return null;}
    private void addressDialog(String id,boolean saved) {
        editId=id;editApproved=saved;List<Stop> source=saved?approved:stops;Stop old=id==null?null:find(id,source);
        LinearLayout form=column();form.setPadding(dp(20),dp(8),dp(20),dp(8));
        if(saved)text(form,"Only approve places you have checked for truck access and enough parking space.",14,MUTED,false);
        String draftPrefix=saved?"truckDraft":"draft";
        EditText label=input(form,"Name (optional)",old==null?prefs.getString(draftPrefix+"Label",""):old.label(),false);
        EditText address=input(form,"Street address, town, country",old==null?prefs.getString(draftPrefix+"Address",""):old.address(),false);
        address.setMinLines(2);address.setMaxLines(4);address.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        address.setFilters(new InputFilter[]{new InputFilter.LengthFilter(300)});
        EditText dwell=null;CheckBox rest=null;Spinner kind=null;
        if(!saved){
            text(form,"Stop type",14,MUTED,false);kind=new Spinner(this);kind.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Pickup","Drop-off","Break"}));kind.setSelection(old==null?1:type(old).equals("pickup")?0:type(old).equals("break")?2:1);form.addView(kind,new LinearLayout.LayoutParams(-1,dp(52)));
            text(form,"Time at this stop (minutes)",14,MUTED,false);dwell=input(form,"Minutes",String.valueOf(old==null?defaultDelay:delay(old)),true);rest=new CheckBox(this);rest.setChecked(kind.getSelectedItemPosition()==2);
            final CheckBox flag=rest;kind.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onItemSelected(android.widget.AdapterView<?> p,View v,int pos,long id){flag.setChecked(pos==2);}public void onNothingSelected(android.widget.AdapterView<?> p){}});
            text(form,"Break means uninterrupted rest, with no loading, fuelling or other work.",13,MUTED,false);
        }
        final EditText minutes=dwell;final CheckBox isRest=rest;
        final Spinner selectedType=kind;activeLabel=label;activeAddress=address;activeMinutes=minutes;activeType=kind;
        if(restoredEntry!=null){label.setText(restoredEntry.getString("entryLabel",label.getText().toString()));address.setText(restoredEntry.getString("entryAddress",address.getText().toString()));if(minutes!=null)minutes.setText(restoredEntry.getString("entryMinutes",minutes.getText().toString()));if(kind!=null){kind.setSelection(restoredEntry.getInt("entryType",kind.getSelectedItemPosition()));isRest.setChecked(kind.getSelectedItemPosition()==2);}restoredEntry=null;}
        TextWatcher draft=new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){if(id==null)prefs.edit().putString(draftPrefix+"Label",label.getText().toString()).putString(draftPrefix+"Address",address.getText().toString()).apply();}public void afterTextChanged(Editable e){}};
        label.addTextChangedListener(draft);address.addTextChangedListener(draft);
        ScrollView formScroll=new ScrollView(this);formScroll.addView(form);
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle(saved?"Approved truck stop":old==null?"Add address":"Edit stop").setView(formScroll).setNegativeButton("Cancel",null).setPositiveButton(old==null?"Done":"Save",null);
        if(old==null&&!saved)builder.setNeutralButton("Next",null);
        entryDialog=builder.create();formOpen=true;
        entryDialog.setOnDismissListener(d->{formOpen=false;entryDialog=null;});
        entryDialog.setOnShowListener(d->{Runnable commit=()->{
            String value=address.getText().toString().trim();
            if(value.isEmpty()){if(old==null){entryDialog.dismiss();screen();}else address.setError("Enter an address");return;}
            if(commitAddress(source,old,label,address,minutes,isRest,selectedType,saved)){entryDialog.dismiss();screen();}
        };entryDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->commit.run());
            if(old==null&&!saved)entryDialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{if(address.getText().toString().trim().isEmpty()){address.setError("Enter an address");return;}if(commitAddress(source,null,label,address,minutes,isRest,selectedType,false)){label.setText("");address.setText("");minutes.setText(String.valueOf(defaultDelay));selectedType.setSelection(1);isRest.setChecked(false);address.requestFocus();toast("Added. Enter the next address.");}});
        });entryDialog.show();
    }
    private boolean commitAddress(List<Stop> source,Stop old,EditText label,EditText address,EditText minutes,CheckBox rest,Spinner selectedType,boolean saved) {
        int dwell=defaultDelay;
        if(minutes!=null){try{dwell=Integer.parseInt(minutes.getText().toString());if(dwell<0||dwell>330||selectedType.getSelectedItemPosition()==2&&dwell<30)throw new NumberFormatException();}catch(Exception e){minutes.setError("Use zero to three hundred thirty minutes; rest needs at least thirty");return false;}}
        try {Stop value=new Stop(old==null?UUID.randomUUID().toString():old.id(),label.getText().toString().trim(),address.getText().toString().trim(),null);
            if(saved){
                setBusy(true,"Finding truck stop address…");
                runTask(()->{List<Address> matches=lookup(value.address());return ()->{screen();new AlertDialog.Builder(this).setTitle("Confirm truck stop location").setItems(matches.stream().map(this::addressLabel).toArray(String[]::new),(d,w)->{Stop resolved=new Stop(value.id(),value.label(),value.address(),point(matches.get(w)));if(old==null)source.add(resolved);else {int index=source.indexOf(old);if(index<0)return;source.set(index,resolved);}prefs.edit().remove("truckDraftLabel").remove("truckDraftAddress").apply();changed();}).setNegativeButton("Cancel",null).show();};});
                return true;
            }
            if(old==null)source.add(value);else source.set(source.indexOf(old),value);
            if(!saved){delays.put(value.id(),dwell);String kind=selectedType.getSelectedItemPosition()==0?"pickup":selectedType.getSelectedItemPosition()==2?"break":"dropoff";stopTypes.put(value.id(),kind);if(kind.equals("break"))restStops.add(value.id());else restStops.remove(value.id());}
            String prefix=saved?"truckDraft":"draft";prefs.edit().remove(prefix+"Label").remove(prefix+"Address").apply();plan=null;save();return true;
        }catch(Exception e){address.setError(e.getMessage());return false;}
    }
    private void startDialog(){LinearLayout f=column();f.setPadding(dp(20),0,dp(20),0);EditText e=input(f,"Leave blank for current location",startAddress,false);new AlertDialog.Builder(this).setTitle("Starting point").setView(f).setNegativeButton("Cancel",null).setNeutralButton("Current location",(d,w)->{startAddress="";prefs.edit().putString("start","").apply();changed();}).setPositiveButton("Save",(d,w)->{startAddress=e.getText().toString().trim();prefs.edit().putString("start",startAddress).apply();changed();}).show();}
    private void settingsDialog(){ScrollView scroll=new ScrollView(this);LinearLayout f=column();f.setPadding(dp(20),0,dp(20),dp(10));scroll.addView(f);
        text(f,"Default allowance at new stops (minutes)",14,MUTED,false);EditText delay=input(f,"Minutes",String.valueOf(defaultDelay),true);
        text(f,"Work since last qualifying break (minutes)",14,MUTED,false);EditText prior=input(f,"Minutes",String.valueOf(priorWork),true);
        text(f,"Total work already completed today (minutes)",14,MUTED,false);EditText daily=input(f,"Minutes",String.valueOf(dailyWork),true);
        text(f,"Rest duration (minutes, minimum thirty)",14,MUTED,false);EditText rest=input(f,"Minutes",String.valueOf(restMinutes),true);
        text(f,"Extra travel time allowance (percent)",14,MUTED,false);EditText margin=input(f,"Percent",String.valueOf(travelMargin),true);
        text(f,"Vehicle maximum speed (km/h)",14,MUTED,false);EditText speed=input(f,"km/h",String.valueOf(maxSpeedKph),true);
        text(f,"Used to slow road estimates on faster sections. Lower road limits and traffic still take priority.",13,MUTED,false);
        CheckBox suggestions=new CheckBox(this);suggestions.setText("Suggest mapped truck parking if no approved stop fits");suggestions.setTextColor(FG);suggestions.setChecked(suggest);f.addView(suggestions);
        button(f,"Set departure date & time",false,this::departureDialog);button(f,"Online planning connection",false,this::connectionDialog);
        text(f,"Breaks are planned before five and a half hours of work. Loading and unloading count. Thirty minutes at a delivery is work unless explicitly marked as rest.",14,MUTED,false);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Trip settings").setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{try {
            int a=Integer.parseInt(delay.getText().toString()),b=Integer.parseInt(prior.getText().toString()),c=Integer.parseInt(daily.getText().toString()),r=Integer.parseInt(rest.getText().toString()),m=Integer.parseInt(margin.getText().toString()),s=Integer.parseInt(speed.getText().toString());
            if(a<0||a>330||b<0||b>330||c<b||c>780||r<30||r>180||m<0||m>100||s<30||s>130)throw new IllegalArgumentException();
            maxSpeedKph=s;prefs.edit().putInt("maxSpeedKph",s).apply();
            defaultDelay=a;priorWork=b;dailyWork=c;restMinutes=r;travelMargin=m;suggest=suggestions.isChecked();prefs.edit().putInt("defaultDelay",a).putInt("priorWork",b).putInt("dailyWork",c).putInt("restMinutes",r).putInt("margin",m).putBoolean("suggest",suggest).apply();d.dismiss();changed();
        }catch(Exception e){toast("Check the minute values. Daily work must include work since your last break.");}}));d.show();
    }
    private void departureDialog(){ZonedDateTime dt=Instant.ofEpochSecond(departure).atZone(ZoneId.systemDefault());new DatePickerDialog(this,(v,y,m,d)->new TimePickerDialog(this,(v2,h,min)->{departure=LocalDateTime.of(y,m+1,d,h,min).atZone(ZoneId.systemDefault()).toEpochSecond();plan=null;screen();},dt.getHour(),dt.getMinute(),true).show(),dt.getYear(),dt.getMonthValue()-1,dt.getDayOfMonth()).show();}
    private void shiftDialog(){
        ZonedDateTime dt=Instant.ofEpochSecond(shiftStart==0?departure:shiftStart).atZone(ZoneId.systemDefault());
        new DatePickerDialog(this,(v,y,m,d)->new TimePickerDialog(this,(v2,h,min)->{
            long selected=LocalDateTime.of(y,m+1,d,h,min).atZone(ZoneId.systemDefault()).toEpochSecond();
            if(selected>departure){toast("Shift start must be before route departure. Set departure first for a future trip.");return;}
            int elapsed=(int)((departure-selected)/60);
            LinearLayout f=column();f.setPadding(dp(20),0,dp(20),dp(12));
            text(f,"Shift started "+time(selected)+". Confirm work completed before this route. Adjust these values for any breaks or time off work.",15,MUTED,false);
            text(f,"Work since last qualifying break (minutes)",14,MUTED,false);EditText since=input(f,"Minutes",String.valueOf(elapsed),true);
            text(f,"Total work completed today (minutes)",14,MUTED,false);EditText total=input(f,"Minutes",String.valueOf(elapsed),true);
            AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Morning shift start").setView(f).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
            dialog.setOnShowListener(x->dialog.getButton(-1).setOnClickListener(b->{try{
                int a=Integer.parseInt(since.getText().toString()),c=Integer.parseInt(total.getText().toString());
                if(a<0||a>330||c<a||c>780||c>elapsed)throw new IllegalArgumentException();
                shiftStart=selected;priorWork=a;dailyWork=c;prefs.edit().putLong("shiftStart",selected).putInt("priorWork",a).putInt("dailyWork",c).apply();dialog.dismiss();changed();
            }catch(Exception e){toast("Enter actual work since your last rest and today. A rest is needed after five and a half hours of work.");}}));dialog.show();
        },dt.getHour(),dt.getMinute(),true).show(),dt.getYear(),dt.getMonthValue()-1,dt.getDayOfMonth()).show();
    }
    private void connectionDialog(){LinearLayout f=column();f.setPadding(dp(20),0,dp(20),dp(10));text(f,"Connect your private planning service. Your Google API key stays on the server.",14,MUTED,false);EditText url=input(f,"HTTPS planning service URL",server,false);url.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);EditText secret=input(f,"Access token",token,false);secret.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);AlertDialog d=new AlertDialog.Builder(this).setTitle("Online planning").setView(f).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{String value=url.getText().toString().trim();try{if(!value.isEmpty()){URI u=new URI(value);if(!"https".equals(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null||secret.getText().toString().trim().isEmpty())throw new Exception();}server=value.replaceAll("/+$","");token=secret.getText().toString().trim();prefs.edit().putString("server",server).putString("token",token).apply();d.dismiss();changed();}catch(Exception e){url.setError("Use an HTTPS URL and access token");}}));d.show();}
    private void approvedDialog(){LinearLayout f=column();f.setPadding(dp(16),0,dp(16),dp(12));text(f,"Your checked locations are tried before online suggestions.",14,MUTED,false);for(Stop s:approved){LinearLayout c=card(f);text(c,s.title(),17,FG,true);text(c,s.address(),14,MUTED,false);LinearLayout r=row(c);small(r,"Edit",()->addressDialog(s.id(),true));small(r,"Remove",()->{approved.remove(s);save();changed();});}button(f,"Add approved truck stop",true,()->addressDialog(null,true));ScrollView scroll=new ScrollView(this);scroll.addView(f);new AlertDialog.Builder(this).setTitle("Approved truck stops").setView(scroll).setPositiveButton("Close",null).show();}
    private void setBusy(boolean value,String message){busy=value;status=message;screen();}
    private void runTask(Callable<Runnable> task){worker.submit(()->{try{Runnable done=task.call();handler.post(()->{if(!destroyed){busy=false;done.run();}});}catch(Exception e){handler.post(()->{if(!destroyed){busy=false;status=e.getMessage()==null?"Could not complete planning. Try again.":e.getMessage();screen();}});}});}
    private List<Address> lookup(String address)throws Exception {
        if(!Geocoder.isPresent())throw new IOException("Address lookup is unavailable on this device. Manual routing still works.");
        Geocoder coder=new Geocoder(this,Locale.getDefault());List<Address> result;
        if(Build.VERSION.SDK_INT>=33){CountDownLatch latch=new CountDownLatch(1);java.util.concurrent.atomic.AtomicReference<List<Address>> out=new java.util.concurrent.atomic.AtomicReference<>();coder.getFromLocationName(address,3,new Geocoder.GeocodeListener(){public void onGeocode(List<Address> list){out.set(list);latch.countDown();}public void onError(String message){latch.countDown();}});if(!latch.await(10,TimeUnit.SECONDS))throw new IOException("Address lookup timed out. Try again.");result=out.get();}
        else result=coder.getFromLocationName(address,3);
        if(result==null||result.isEmpty())throw new IOException("Could not locate: "+address+". Add the town and country, then retry.");return result;
    }
    private Point point(Address a){return new Point(a.getLatitude(),a.getLongitude());}
    private String addressLabel(Address a){return a.getMaxAddressLineIndex()>=0?a.getAddressLine(0):a.getLatitude()+", "+a.getLongitude();}
    private void withStart(Consumer<Point> done){if(!startAddress.isEmpty()){setBusy(true,"Finding starting point…");runTask(()->{List<Address> a=lookup(startAddress);return ()->{screen();new AlertDialog.Builder(this).setTitle("Confirm starting point").setItems(a.stream().map(this::addressLabel).toArray(String[]::new),(d,w)->done.accept(point(a.get(w)))).setNegativeButton("Cancel",null).show();};});return;}
        pendingLocation=done;if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED&&checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},45);return;}getLocation();}
    private void getLocation(){setBusy(true,"Finding current location…");
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED&&checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){locationFailed();return;}
        try {
        String provider=locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)?LocationManager.GPS_PROVIDER:LocationManager.NETWORK_PROVIDER;
        if(!locationManager.isProviderEnabled(provider))throw new Exception();
        Location old=locationManager.getLastKnownLocation(provider);if(old!=null&&SystemClock.elapsedRealtimeNanos()-old.getElapsedRealtimeNanos()<120000000000L&&old.hasAccuracy()&&old.getAccuracy()<=250){locationReady(old);return;}
        locationListener=new LocationListener(){public void onLocationChanged(Location l){if(l.hasAccuracy()&&l.getAccuracy()<=250)locationReady(l);}public void onProviderEnabled(String s){}public void onProviderDisabled(String s){}public void onStatusChanged(String s,int i,Bundle b){}};
        locationManager.requestLocationUpdates(provider,1000,0,locationListener,Looper.getMainLooper());handler.postDelayed(locationTimeout,20000);
    }catch(Exception e){locationFailed();}}
    private final Runnable locationTimeout=this::locationFailed;
    private void stopLocation(){handler.removeCallbacks(locationTimeout);if(locationListener!=null)try{locationManager.removeUpdates(locationListener);}catch(Exception ignored){}locationListener=null;}
    private void locationFailed(){stopLocation();pendingLocation=null;busy=false;status="Current location unavailable. Enable location or enter a starting address.";screen();}
    private void locationReady(Location l){stopLocation();busy=false;Consumer<Point> next=pendingLocation;pendingLocation=null;if(next!=null)next.accept(new Point(l.getLatitude(),l.getLongitude()));}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);if(request==45){if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED||checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED)getLocation();else locationFailed();}}
    private void resolveStops(Consumer<List<Stop>> done){setBusy(true,"Finding addresses…");ArrayList<Stop> snapshot=new ArrayList<>(stops);runTask(()->{List<List<Address>> matches=new ArrayList<>();for(Stop s:snapshot)matches.add(lookup(s.address()));return ()->confirmMatches(snapshot,matches,done);});}
    private void confirmMatches(List<Stop> snapshot,List<List<Address>> matches,Consumer<List<Stop>> done){int[] choices=new int[snapshot.size()];LinearLayout f=column();f.setPadding(dp(16),0,dp(16),dp(8));text(f,"Check each matched address before continuing.",15,MUTED,false);for(int i=0;i<snapshot.size();i++){final int index=i;List<Address> m=matches.get(i);Stop s=snapshot.get(i);LinearLayout c=card(f);text(c,s.title(),17,FG,true);Button b=button(c,addressLabel(m.get(0)),false,()->new AlertDialog.Builder(this).setTitle("Choose address").setItems(m.stream().map(this::addressLabel).toArray(String[]::new),(d,w)->{choices[index]=w;((Button)c.getChildAt(c.getChildCount()-1)).setText(addressLabel(m.get(w)));}).show());}ScrollView scroll=new ScrollView(this);scroll.addView(f);new AlertDialog.Builder(this).setTitle("Confirm locations").setView(scroll).setNegativeButton("Cancel",(d,w)->screen()).setPositiveButton("Use locations",(d,w)->{List<Stop> resolved=new ArrayList<>();for(int i=0;i<snapshot.size();i++){Stop s=snapshot.get(i);resolved.add(new Stop(s.id(),s.label(),s.address(),point(matches.get(i).get(choices[i]))));}done.accept(resolved);}).show();}
    private void autoOrganise(){withStart(start->resolveStops(resolved->{CheckBox last=new CheckBox(this);last.setText("Keep the last stop as my final destination");last.setPadding(dp(20),dp(12),dp(20),dp(12));new AlertDialog.Builder(this).setTitle("Auto organise").setMessage("Suggests nearest next stops using distance between locations. Actual road travel may differ.").setView(last).setNegativeButton("Cancel",null).setPositiveButton("Organise",(d,w)->{stops.clear();stops.addAll(organise(resolved,start,last.isChecked()));changed();status="Suggested order ready. Drag or use arrows to adjust it.";screen();}).show();}));}
    private void estimate(){if(server.isEmpty()){connectionDialog();return;}if(departure<System.currentTimeMillis()/1000-300)departure=System.currentTimeMillis()/1000;withStart(start->resolveStops(resolved->{setBusy(true,"Calculating road times and break locations…");runTask(()->{
        JSONArray jobs=new JSONArray();for(Stop s:resolved)jobs.put(new JSONObject().put("id",s.id()).put("label",s.title()).put("address",s.address()).put("type",type(s)).put("lat",s.point().lat()).put("lon",s.point().lon()).put("dwellMinutes",delay(s)).put("rest",restStops.contains(s.id())));
        JSONArray saved=new JSONArray();for(Stop s:new ArrayList<>(approved)){Point p=s.point();if(p==null)throw new IOException("Confirm the saved truck stop location by editing it: "+s.title());saved.put(new JSONObject().put("id",s.id()).put("label",s.title()).put("address",s.address()).put("lat",p.lat()).put("lon",p.lon()));}
        JSONObject request=new JSONObject().put("start",new JSONObject().put("lat",start.lat()).put("lon",start.lon())).put("stops",jobs).put("approved",saved).put("departure",departure).put("priorWorkMinutes",priorWork).put("dailyWorkMinutes",dailyWork).put("restMinutes",restMinutes).put("travelMarginPercent",travelMargin).put("maxSpeedKph",maxSpeedKph).put("suggest",suggest);
        JSONObject result=postPlan(request);validatePlan(result,resolved);return ()->reviewPlan(result);
    });}));}
    private JSONObject postPlan(JSONObject request)throws Exception {HttpURLConnection c=(HttpURLConnection)new URL(server+"/plan").openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(20000);c.setReadTimeout(120000);c.setRequestMethod("POST");c.setRequestProperty("Content-Type","application/json");c.setRequestProperty("Authorization","Bearer "+token);c.setDoOutput(true);try{try(OutputStream o=c.getOutputStream()){o.write(request.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));}int code=c.getResponseCode();InputStream raw=code>=200&&code<300?c.getInputStream():c.getErrorStream();if(raw==null)throw new IOException("Planning service unavailable.");ByteArrayOutputStream b=new ByteArrayOutputStream();try(InputStream in=raw){byte[] buffer=new byte[8192];int n;while((n=in.read(buffer))!=-1){b.write(buffer,0,n);if(b.size()>1000000)throw new IOException("Planning response too large.");}}JSONObject result=new JSONObject(b.toString("UTF-8"));if(code!=200)throw new IOException(result.optString("error","Planning service unavailable."));if(!result.has("events")||!result.has("finish"))throw new IOException("Incomplete planning response.");return result;}finally{c.disconnect();}}
    private void validatePlan(JSONObject result,List<Stop> expected)throws Exception {
        JSONArray events=result.getJSONArray("events");int index=0;long previous=departure;
        for(int i=0;i<events.length();i++){
            JSONObject e=events.getJSONObject(i);long arrival=e.getLong("arrival"),leave=e.getLong("departure");new Point(e.getDouble("lat"),e.getDouble("lon"));
            if(arrival<previous||leave<arrival)throw new IOException("Invalid estimated times returned by planning service.");
            if(e.optBoolean("automaticBreak")){if(leave-arrival<1800)throw new IOException("Planning service returned a short rest break.");}
            else {if(index>=expected.size()||!expected.get(index++).id().equals(e.getString("id")))throw new IOException("Planning service omitted or reordered your stops.");}
            previous=leave;
        }
        if(index!=expected.size()||result.getLong("finish")!=previous)throw new IOException("Incomplete journey plan.");
    }
    private void reviewPlan(JSONObject result){JSONArray events=result.optJSONArray("events");LinearLayout f=column();f.setPadding(dp(16),0,dp(16),dp(12));text(f,"Check suggested break locations and access before using this plan.",15,MUTED,false);ArrayList<CheckBox> confirmations=new ArrayList<>();for(int i=0;i<events.length();i++){JSONObject e=events.optJSONObject(i);if(e==null)continue;LinearLayout c=card(f);text(c,typeLabel(e.optString("type"))+" · "+e.optString("label"),18,e.optBoolean("automaticBreak")?BLUE:FG,true);text(c,"Arrive "+time(e.optLong("arrival"))+"\nLeave "+time(e.optLong("departure")),14,FG,false);if(e.optBoolean("automaticBreak")){text(c,e.optString("evidence"),14,MUTED,false);button(c,"Inspect location in Google Maps",false,()->openUrl("https://www.google.com/maps/search/?api=1&query="+Uri.encode(e.optDouble("lat")+","+e.optDouble("lon"))));CheckBox check=new CheckBox(this);check.setText(e.optBoolean("approved")?"Use this approved truck stop":"I checked truck access and parking; use this stop");check.setTextColor(FG);check.setChecked(e.optBoolean("approved"));c.addView(check);confirmations.add(check);}}
        text(f,"Google Maps estimates with your travel allowance; this does not check truck dimensions, road restrictions, cumulative weekly hours or actual rest taken.",13,MUTED,false);ScrollView scroll=new ScrollView(this);scroll.addView(f);AlertDialog d=new AlertDialog.Builder(this).setTitle("Review journey plan").setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Use plan",null).create();d.setOnShowListener(v->d.getButton(-1).setOnClickListener(x->{for(CheckBox c:confirmations)if(!c.isChecked()){toast("Check each proposed break stop before using the plan.");return;}plan=result;status="Estimates ready. Recalculate after changes or delays.";d.dismiss();screen();}));d.show();}
    private void openRoute(){List<Stop> route=new ArrayList<>();if(plan!=null){JSONArray events=plan.optJSONArray("events");for(int i=0;i<events.length();i++){JSONObject e=events.optJSONObject(i);if(e==null)continue;String address=e.optString("address");if(address.isEmpty())address=e.optDouble("lat")+","+e.optDouble("lon");route.add(new Stop(e.optString("id",UUID.randomUUID().toString()),e.optString("label"),address,new Point(e.optDouble("lat"),e.optDouble("lon"))));}}else route.addAll(stops);
        try{List<Section> parts=sections(route,startAddress);if(parts.size()==1){openUrl(parts.get(0).url());return;}String[] labels=new String[parts.size()];int n=1;for(int i=0;i<parts.size();i++){Section p=parts.get(i);labels[i]="Part "+(i+1)+" · stops "+n+"–"+(n+p.stops().size()-1)+"\nTo "+p.stops().get(p.stops().size()-1).title();n+=p.stops().size();}new AlertDialog.Builder(this).setTitle("Route sections").setMessage("Google Maps has a mobile stop limit. Open each part in order; all stops are included.").setPositiveButton("Choose part",(d,w)->new AlertDialog.Builder(this).setTitle("Open route part").setItems(labels,(d2,j)->openUrl(parts.get(j).url())).setNegativeButton("Close",null).show()).setNegativeButton("Close",null).show();}catch(Exception e){toast(e.getMessage());}}
    private void openUrl(String url){try{Intent intent=new Intent(Intent.ACTION_VIEW,Uri.parse(url));intent.setPackage("com.google.android.apps.maps");try{startActivity(intent);}catch(ActivityNotFoundException e){intent.setPackage(null);startActivity(intent);}}catch(Exception e){toast("No map or browser app is available.");}}
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putBoolean("entry",formOpen);state.putString("editId",editId);state.putBoolean("editApproved",editApproved);state.putLong("departure",departure);state.putLong("shiftStart",shiftStart);if(plan!=null)state.putString("plan",plan.toString());if(formOpen){state.putString("entryLabel",activeLabel.getText().toString());state.putString("entryAddress",activeAddress.getText().toString());if(activeMinutes!=null)state.putString("entryMinutes",activeMinutes.getText().toString());if(activeType!=null)state.putInt("entryType",activeType.getSelectedItemPosition());}}
    @Override protected void onResume(){super.onResume();if(!busy&&body!=null)screen();}
    @Override protected void onStop(){super.onStop();if(locationListener!=null){stopLocation();busy=false;pendingLocation=null;status="Location lookup paused. Try again when ready.";}}
    @Override protected void onDestroy(){destroyed=true;stopLocation();worker.shutdownNow();handler.removeCallbacksAndMessages(null);if(entryDialog!=null)entryDialog.dismiss();super.onDestroy();}
}
