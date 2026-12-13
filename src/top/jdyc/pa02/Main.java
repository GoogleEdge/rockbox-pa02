package top.jdyc.pa02;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.usb.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

public final class Main extends Activity {
    private static final String PERMISSION="top.jdyc.pa02.USB";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private UsbManager usb;
    private TextView state, info, report;
    private Button scan, query, compat, storage, save;
    private boolean busy;
    private String current="", snapshot="";
    private int generation;
    private final BroadcastReceiver events=new BroadcastReceiver() {
        public void onReceive(Context c, Intent intent) {
            if (PERMISSION.equals(intent.getAction())) {
                UsbDevice d=single();
                if (!busy && d!=null && usb.hasPermission(d)) read(d,false);
                else if (!busy) state.setText("未授权或已拔出 · 点击重新识别");
            } else refresh(false);
        }
    };

    private int dp(int x) { return Math.round(x*getResources().getDisplayMetrics().density); }
    private TextView label(LinearLayout box,String s,int size,int color) {
        TextView t=new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(0,dp(6),0,dp(6));
        box.addView(t);
        return t;
    }

    private Button button(LinearLayout box,String s,int color,View.OnClickListener listener) {
        Button b=new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        GradientDrawable background=new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(14));
        b.setBackground(background);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(52));
        p.topMargin=dp(10);
        box.addView(b,p);
        b.setOnClickListener(listener);
        return b;
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        usb=(UsbManager)getSystemService(USB_SERVICE);
        ScrollView scroll=new ScrollView(this);
        scroll.setBackgroundColor(0xff101b28);
        LinearLayout box=new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22),dp(32),dp(22),dp(38));
        scroll.addView(box);
        scroll.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(scroll);
        label(box,"USB  /  只读诊断     ·     0.1.2",13,0xff65ead0);
        label(box,"PA02 Toolbox",30,Color.WHITE).setTypeface(Typeface.DEFAULT_BOLD);
        state=label(box,"",18,0xff65ead0);
        info=label(box,"",15,0xffcddae7);
        label(box,"仅限普通存储模式 · 未经 PA02 实机验证\n不切换 ADFU，不写 Flash。请先结束文件传输。",14,0xfff5c586);
        scan=button(box,"重新识别并读取描述符",0xff344b66,v->refresh(true));
        query=button(box,"只读查询  ·  INQUIRY",0xff007869,v->confirm(false,false));
        compat=button(box,"弹出后临时接管 · INQUIRY",0xff96511b,v->confirm(true,false));
        storage=button(box,"弹出后探测存储 · LUN / 容量",0xff007869,v->confirm(true,true));
        save=button(box,"导出 TXT 报告",0xff344b66,v->{
            snapshot=current;
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE,"PA02-"+System.currentTimeMillis()+".txt"),8);
        });
        label(box,"请保存到手机本地，不要选择播放器。报告包含 USB 标识和通信数据。",13,0xffaabed2);
        label(box,"通信记录",17,Color.WHITE);
        report=label(box,"",12,0xffb9cee2);
        report.setTypeface(Typeface.MONOSPACE);
        report.setTextIsSelectable(true);
        IntentFilter filter=new IntentFilter(PERMISSION);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        if (Build.VERSION.SDK_INT>=33) registerReceiver(events,filter,RECEIVER_NOT_EXPORTED);
        else registerReceiver(events,filter);
        refresh(true);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        refresh(true);
    }

    private UsbDevice single() {
        UsbDevice found=null;
        for (UsbDevice d:usb.getDeviceList().values()) {
            if (d.getVendorId()!=0x10d6 || d.getProductId()!=0x1101) continue;
            if (found!=null) return null;
            found=d;
        }
        return found;
    }

    private void controls() {
        scan.setEnabled(!busy);
        UsbDevice d=single();
        query.setEnabled(!busy && d!=null && usb.hasPermission(d) && Probe.match(d)!=null);
        compat.setEnabled(query.isEnabled() && Build.VERSION.SDK_INT>=24);
        storage.setEnabled(compat.isEnabled());
        save.setEnabled(!busy && !current.isEmpty());
        for (Button b:new Button[]{scan,query,compat,storage,save}) b.setAlpha(b.isEnabled()?1f:0.42f);
    }

    private void refresh(boolean ask) {
        controls();
        if (busy) return;
        UsbDevice d=single();
        if (d==null) {
            int count=0;
            boolean recovery=false;
            for (UsbDevice u:usb.getDeviceList().values()) if (u.getVendorId()==0x10d6) {
                if (u.getProductId()==0x1101) count++;
                if (u.getProductId()==0x10d6) recovery=true;
            }
            state.setText(count>1?"请只连接一台播放器":recovery?"疑似 ADFU · 禁止通信":"等待 OTG 连接");
            info.setText(current.isEmpty()?"请连接开机状态的 PA02。":"下方保留上一次报告。");
            return;
        }
        state.setText("10D6:1101  ·  PA02 候选");
        info.setText("共享 USB 标识，无法单独确认型号。");
        if (usb.hasPermission(d)) read(d,false);
        else if (ask) {
            try {
                PendingIntent pi=PendingIntent.getBroadcast(this,0,new Intent(PERMISSION)
                    .setPackage(getPackageName()),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
                usb.requestPermission(d,pi);
            } catch (RuntimeException e) { info.setText("无法申请 USB 权限 "+e); }
        } else info.setText("请点击重新识别并授权。");
    }

    private void confirm(boolean takeover,boolean layout) {
        UsbDevice expected=single();
        if (expected==null || busy) return;
        new AlertDialog.Builder(this).setTitle(takeover?"确认所有 ACTIONS 卷已安全弹出":"确认连接的是 PA02")
            .setMessage(takeover?
                "请保持 OTG 连接，确认通知栏中每个 ACTIONS U 盘均已安全弹出，且没有文件操作。若仍被占用，将尝试断开系统存储驱动。"+(layout?"仅读取逻辑单元数量、设备信息与容量，不读扇区。":"只发送一次 INQUIRY。")+"未弹出可能损坏文件。释放后系统可能重新挂载。无法确认时请取消。":
                "只发送一次标准 INQUIRY。请先停止文件读写，查询期间不要拔线。")
            .setNegativeButton("取消",null).setPositiveButton(takeover?"已全部弹出，查询一次":"开始查询",(dialog,which)->{
                UsbDevice d=single();
                if (d!=null && expected.equals(d) && usb.hasPermission(d) && !busy) read(d,true,takeover,layout);
                else refresh(false);
            }).show();
    }

    private String summary(UsbDevice d) {
        StringBuilder b=new StringBuilder("PA02 Toolbox 0.1.2  /  未实机验证\n");
        b.append(new Date()).append("  Android API ").append(Build.VERSION.SDK_INT)
            .append("\n10D6:1101  ").append(d.getDeviceName()).append("\n")
            .append(d.getManufacturerName()).append(" / ").append(d.getProductName())
            .append(" / ").append(d.getVersion()).append("\n");
        for (int k=0;k<d.getConfigurationCount();k++) {
            UsbConfiguration c=d.getConfiguration(k);
            b.append("Config ").append(c.getId()).append(" mA=").append(c.getMaxPower())
                .append(" self=").append(c.isSelfPowered()).append(" wake=").append(c.isRemoteWakeup()).append("\n");
            for (int i=0;i<c.getInterfaceCount();i++) {
                UsbInterface f=c.getInterface(i);
                b.append(String.format(Locale.US,"IF %d alt %d %02X/%02X/%02X\n",f.getId(),
                    f.getAlternateSetting(),f.getInterfaceClass(),f.getInterfaceSubclass(),f.getInterfaceProtocol()));
                for (int j=0;j<f.getEndpointCount();j++) b.append(f.getEndpoint(j)).append("\n");
            }
        }
        return b.toString();
    }

    private void read(UsbDevice d,boolean bulk) { read(d,bulk,false,false); }

    private void read(UsbDevice d,boolean bulk,boolean takeover,boolean layout) {
        busy=true;
        controls();
        int token=++generation;
        info.setText(bulk?"正在读取描述符和查询设备…":"正在读取 USB 描述符…");
        worker.execute(()->{
            String header="10D6:1101\n", outcome="";
            Probe p=null;
            UsbDeviceConnection c=null;
            try {
                header=summary(d);
                if (!d.equals(single()) || !usb.hasPermission(d)) throw new IOException("设备或授权已改变");
                c=usb.openDevice(d);
                if (c==null) throw new IOException("无法打开 USB 设备");
                p=new Probe(d,c);
                p.identify(d.getManufacturerName()+" "+d.getProductName());
                p.descriptors();
                p.line("mode="+(layout?"storage layout":takeover?"guarded takeover":bulk?"normal inquiry":"descriptors"));
                outcome=bulk?p.inquiry(this,takeover,layout):Probe.match(d)!=null?"接口匹配 · 尚未发送 Bulk":"接口不匹配 · 已禁用 Bulk";
            } catch (Exception ex) { outcome="通信中止 "+ex; }
            finally { if (c!=null) c.close(); }
            String status=outcome+"\n"+(p==null?"主控未知":p.result());
            String full=header+(p==null?"":p.log.toString())+"\n"+status+"\n";
            runOnUiThread(()->{
                if (isDestroyed() || generation!=token) return;
                if (bulk || current.isEmpty()) current=full;
                else current=full+"\n—— 上一次记录 ——\n"+current.split("—— 上一次记录 ——",2)[0];
                report.setText(current);
                busy=false;
                state.setText(d.equals(single())?"10D6:1101  ·  PA02 候选":"连接已变化 · 请重新识别");
                info.setText(status);
                controls();
            });
        });
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=8 || result!=RESULT_OK || data==null || data.getData()==null) return;
        String content=snapshot;
        worker.execute(()->{
            try {
                try (OutputStream stream=getContentResolver().openOutputStream(data.getData(),"wt")) {
                    if (stream==null) throw new IOException("无法打开目标文件");
                    stream.write(content.getBytes(StandardCharsets.UTF_8));
                }
                toast("报告已导出");
            } catch (Exception e) { toast("导出失败 "+e); }
        });
    }
    private void toast(String s) { runOnUiThread(()->Toast.makeText(this,s,Toast.LENGTH_LONG).show()); }
    @Override protected void onDestroy() {
        unregisterReceiver(events);
        worker.shutdown();
        super.onDestroy();
    }
}
