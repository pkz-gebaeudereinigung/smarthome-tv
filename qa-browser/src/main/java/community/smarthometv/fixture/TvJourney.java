package community.smarthometv.fixture;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.*;
import android.util.AtomicFile;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;

/** A fixture-only instrumentation journey. Installed exclusively on disposable TV AVDs. */
public final class TvJourney extends Instrumentation {
    private static final String APP = "community.smarthometv";
    private UiAutomation ui;
    private File evidence;

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if (!Arrays.asList("ranchu","goldfish").contains(android.os.Build.HARDWARE))
                throw new IllegalStateException("Disposable emulator required");
            evidence = new File(getContext().getFilesDir(),"qa-evidence");
            if (!evidence.isDirectory() && !evidence.mkdir()) throw new IOException("Evidence directory");
            ui = getUiAutomation();
            android.accessibilityservice.AccessibilityServiceInfo service = ui.getServiceInfo();
            service.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    | android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            ui.setServiceInfo(service);
            journey();
            result.putString("outcome","PASS");
            finish(-1,result);
        } catch (Exception e) {
            result.putString("outcome","FAIL " + e.getClass().getSimpleName() + " " + e.getMessage());
            finish(0,result);
        }
    }
    private void mark(String line) throws IOException {
        try (FileOutputStream file = new FileOutputStream(new File(evidence,"journey.txt"),true)) {
            file.write((line+"\n").getBytes(StandardCharsets.UTF_8));
            file.getFD().sync();
        }
        Bundle status = new Bundle();
        status.putString("gate",line);
        sendStatus(1,status);
    }
    private String shell(String command) throws IOException {
        try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[2048];
            int n;
            while ((n=input.read(buffer)) >= 0) {
                if (data.size()+n > 65536) throw new IOException("Shell output limit");
                data.write(buffer,0,n);
            }
            return data.toString("UTF-8");
        }
    }
    private void key(int code) {
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{KeyEvent.ACTION_DOWN,KeyEvent.ACTION_UP}) {
            KeyEvent event = new KeyEvent(now,SystemClock.uptimeMillis(),action,code,0,0,-1,0,0,InputDevice.SOURCE_DPAD);
            if (!ui.injectInputEvent(event,true)) throw new IllegalStateException("Key injection failed");
        }
        SystemClock.sleep(160);
    }
    private AccessibilityNodeInfo find(AccessibilityNodeInfo n,String wanted) {
        if (n == null) return null;
        if (wanted.contentEquals(n.getText()==null ? "" : n.getText()) ||
            wanted.contentEquals(n.getContentDescription()==null ? "" : n.getContentDescription()) ||
            wanted.equals(n.getViewIdResourceName()) || wanted.contentEquals(n.getClassName()==null?"":n.getClassName())) return n;
        for (int i=0;i<n.getChildCount();i++) {
            AccessibilityNodeInfo found=find(n.getChild(i),wanted);
            if (found!=null) return found;
        }
        return null;
    }
    private AccessibilityNodeInfo await(String label) {
        long end=SystemClock.uptimeMillis()+65000;
        do {
            AccessibilityNodeInfo n=find(ui.getRootInActiveWindow(),label);
            if(n!=null) return n;
            SystemClock.sleep(180);
        } while(SystemClock.uptimeMillis()<end);
        throw new IllegalStateException("Missing fixture UI: "+label);
    }
    private long choose(String label) {
        // All fixture menus open at row zero. Return there explicitly before counting native list rows.
        await("android.widget.ListView");
        AccessibilityNodeInfo target=find(ui.getRootInActiveWindow(),label);
        if(target!=null && (target.isSelected() || target.isFocused())) {
            long selected=SystemClock.elapsedRealtime();
            key(KeyEvent.KEYCODE_DPAD_CENTER); return selected;
        }
        for(int i=0;i<9;i++) key(KeyEvent.KEYCODE_DPAD_UP);
        AccessibilityNodeInfo list=await("android.widget.ListView");
        int index=-1;
        for(int i=0;i<list.getChildCount();i++) {
            if(find(list.getChild(i),label)!=null) { index=i; break; }
        }
        if(index<0) throw new IllegalStateException("Missing fixture row: "+label);
        for(int i=0;i<index;i++) key(KeyEvent.KEYCODE_DPAD_DOWN);
        long selected=SystemClock.elapsedRealtime();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        return selected;
    }
    private void confirm() {
        for(int direction:new int[]{KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_DOWN}) {
            AccessibilityNodeInfo button=await("android:id/button1");
            if(button.isFocused()) { key(KeyEvent.KEYCODE_DPAD_CENTER); return; }
            key(direction);
        }
        throw new IllegalStateException("No focus on OK");
    }
    private JSONObject metrics() throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL("http://10.0.2.2:18123/fixture-status").openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(5000); c.setReadTimeout(5000); c.setInstanceFollowRedirects(false);
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(c.getInputStream(),StandardCharsets.UTF_8))) {
            return new JSONObject(reader.readLine());
        } finally {c.disconnect();}
    }
    private Bitmap frame(String name) throws Exception {
        AccessibilityNodeInfo marker=await("Live camera video");
        if(!APP.contentEquals(marker.getPackageName()) || !marker.isVisibleToUser()) throw new IllegalStateException("Video surface hidden");
        Bitmap full=ui.takeScreenshot();
        if(full==null) throw new IOException("Screenshot unavailable");
        try(FileOutputStream f=new FileOutputStream(new File(evidence,name+".png"))) {
            if(!full.compress(Bitmap.CompressFormat.PNG,100,f)) throw new IOException("Frame capture failed");
        }
        return full;
    }
    private static double delta(Bitmap a,Bitmap b) {
        double sum=0; int count=0;
        for(int y=a.getHeight()/4;y<3*a.getHeight()/4;y+=5) for(int x=a.getWidth()/4;x<3*a.getWidth()/4;x+=5) {
            int p=a.getPixel(x,y), q=b.getPixel(x,y);
            for(int shift:new int[]{0,8,16}) sum+=Math.abs(((p>>shift)&255)-((q>>shift)&255));
            count+=3;
        }
        return sum/count;
    }
    private void video(String exit,int code) throws Exception {
        int before=metrics().getInt("segment");
        long selected=choose("Test pattern");
        await("Live camera video");
        mark(exit+" rendered first frame on visible player; selection to observed callback marker ms="+(SystemClock.elapsedRealtime()-selected));
        Bitmap a=frame(exit+"-a");
        double change=0;
        for(int i=0;i<4 && change<=1;i++) {
            SystemClock.sleep(470);
            Bitmap b=frame(exit+"-b");
            change=delta(a,b); b.recycle();
        }
        a.recycle();
        if(change<=1 || metrics().getInt("segment")<=before) throw new IllegalStateException("Missing video motion");
        int active=metrics().getInt("manifest");
        long deadline=SystemClock.uptimeMillis()+18000;
        while(metrics().getInt("manifest")==active && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(300);
        if(metrics().getInt("manifest")==active) throw new IllegalStateException("Missing live polling");
        key(code);
        if(code==KeyEvent.KEYCODE_BACK) await("Test pattern");
        else {
            SystemClock.sleep(1500);
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            if(root==null || APP.contentEquals(root.getPackageName())) throw new IllegalStateException("Home did not leave app");
        }
        SystemClock.sleep(1500);
        JSONObject start=metrics();
        SystemClock.sleep(6000);
        JSONObject end=metrics();
        for(String name:new String[]{"manifest","segment"}) if(start.getInt(name)!=end.getInt(name)) throw new IllegalStateException("Continued HLS traffic");
        mark(exit+" motion RGB delta="+change+"; six seconds quiet; manifests="+end.getInt("manifest")+" segments="+end.getInt("segment"));
    }
    private void launch() throws IOException {shell("am start -a android.intent.action.MAIN -n "+APP+"/.MainActivity");}
    private void journey() throws Exception {
        launch();
        await("Enter local server address"); key(KeyEvent.KEYCODE_DPAD_CENTER);
        AccessibilityNodeInfo field=await("android.widget.EditText");
        Bundle args=new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"http://10.0.2.2:18123");
        if(!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)) throw new IllegalStateException("URL entry failed");
        for (android.view.accessibility.AccessibilityWindowInfo window : ui.getWindows()) {
            if (window.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                key(KeyEvent.KEYCODE_BACK);
                break;
            }
        }
        confirm();
        await("Use unencrypted HTTP on this LAN?"); confirm();
        mark("Launcher, address entry and explicit HTTP confirmation passed");
        await("Approve synthetic household"); key(KeyEvent.KEYCODE_DPAD_CENTER);
        await("House"); mark("Synthetic S256 approval returned to dashboard catalog");
        choose("House"); await("Toggle dashboard favorite"); choose("Toggle dashboard favorite");
        await("★  House"); choose("★  House"); await("Overview"); choose("Overview");
        await("Unsupported card · custom:fixture-map"); choose("Set as start view");
        int refresh=metrics().getInt("refresh");
        shell("am force-stop "+APP); launch();
        await("Unsupported card · custom:fixture-map");
        if(metrics().getInt("refresh")<=refresh) throw new IllegalStateException("Missing restart refresh");
        choose("Dashboards"); await("★  House"); choose("Home"); await("Unsupported card · custom:fixture-map");
        mark("D-pad dashboard, favorite and start persisted; Keystore refresh after force-stop; in-app Home passed");
        choose("Cameras"); await("Test pattern");
        if(metrics().getInt("segment")!=0) throw new IllegalStateException("Overview started playback");
        video("Back",KeyEvent.KEYCODE_BACK);
        video("Background",KeyEvent.KEYCODE_HOME);
    }
}
