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
    private Button scan, query, compat, storage, save, enter, chip;
    volatile boolean foreground;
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
        label(box,"USB  /  实验版     ·     0.2.0",13,0xff65ead0);
        label(box,"PA02 Toolbox",30,Color.WHITE).setTypeface(Typeface.DEFAULT_BOLD);
        state=label(box,"",18,0xff65ead0);
        info=label(box,"",15,0xffcddae7);
        label(box,"ADFU 会重启播放器，退出方式未知。\n不写 Flash，不上传程序。插线不会自动切换。",14,0xfff5c586);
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
        enter=button(box,"实验 · 重启到 ADFU",0xff993636,v->confirmEntry());
        chip=button(box,"ADFU · 读取芯片信息",0xff007869,v->confirmChip());
        current=getSharedPreferences("probe",0).getString("trace","");
        label(box,"通信记录",17,Color.WHITE);
        report=label(box,"",12,0xffb9cee2);
        report.setTypeface(Typeface.MONOSPACE);
        report.setTextIsSelectable(true);
        report.setText(current);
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
            if (d.getVendorId()!=0x10d6 || (d.getProductId()!=0x1101 && d.getProductId()!=0x10d6)) continue;
            if (found!=null) return null;
            found=d;
        }
        return found;
    }

    private String mode(UsbDevice d) {
        return d.getProductId()==0x10d6?"10D6:10D6 · 疑似 ADFU":"10D6:1101 · PA02 候选";
    }

    private void controls() {
        scan.setEnabled(!busy);
        UsbDevice d=single();
        query.setEnabled(!busy && d!=null && usb.hasPermission(d) && Probe.match(d)!=null);
        compat.setEnabled(query.isEnabled() && Build.VERSION.SDK_INT>=24);
        storage.setEnabled(compat.isEnabled());
        boolean attempted=getSharedPreferences("probe",0).getBoolean("attempt",false);
        boolean recovery=d!=null && d.getProductId()==0x10d6;
        chip.setVisibility(recovery?View.VISIBLE:View.GONE);
        enter.setVisibility(recovery?View.GONE:View.VISIBLE);
        enter.setEnabled(!attempted && compat.isEnabled() && usb.getDeviceList().size()==1);
        if (attempted) enter.setText("已尝试切换 · 禁止重复发送");
        chip.setEnabled(!busy && recovery && attempted && usb.hasPermission(d) && usb.getDeviceList().size()==1);
        save.setEnabled(!busy && !current.isEmpty());
        for (Button b:new Button[]{scan,query,compat,storage,save,enter,chip}) b.setAlpha(b.isEnabled()?1f:0.42f);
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
        state.setText(mode(d));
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
        StringBuilder b=new StringBuilder("PA02 Toolbox 0.2.0  /  未实机验证\n");
        b.append(new Date()).append("  Android API ").append(Build.VERSION.SDK_INT)
            .append("\n").append(mode(d)).append("  ").append(d.getDeviceName()).append("\n")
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
            String header=mode(d)+"\n", outcome="";
            Probe p=null;
            UsbDeviceConnection c=null;
            try {
                header=summary(d);
                if (!d.equals(single()) || !usb.hasPermission(d)) throw new IOException("设备或授权已改变");
                c=usb.openDevice(d);
                if (c==null) throw new IOException("无法打开 USB 设备");
                p=new Probe(d,c);
                p.identify(d.getManufacturerName()+" "+d.getProductName());
                if (d.getProductId()==0x10d6) {
                    byte[] raw=c.getRawDescriptors();
                    if (raw!=null) p.line("ADFU candidate descriptors\n"+Probe.hex(raw,raw.length));
                } else p.descriptors();
                p.line("mode="+(layout?"storage layout":takeover?"guarded takeover":bulk?"normal inquiry":"descriptors"));
                outcome=d.getProductId()==0x10d6?"疑似 ADFU · 仅获取描述符，未发送命令":bulk?p.inquiry(this,takeover,layout):Probe.match(d)!=null?"接口匹配 · 尚未发送 Bulk":"接口不匹配 · 已禁用 Bulk";
            } catch (Exception ex) { outcome="通信中止 "+ex; }
            finally { if (c!=null) c.close(); }
            String status=outcome+"\n"+(p==null?"主控未知":p.result());
            String full=header+(p==null?"":p.log.toString())+"\n"+status+"\n";
            runOnUiThread(()->{
                if (isDestroyed() || generation!=token) return;
                String trace=getSharedPreferences("probe",0).getString("trace","");
                if (!trace.isEmpty()) current=full+"\n—— ADFU 记录 ——\n"+trace;
                else if (bulk || current.isEmpty()) current=full;
                else current=full+"\n—— 上一次记录 ——\n"+current.split("—— 上一次记录 ——",2)[0];
                report.setText(current);
                busy=false;
                state.setText(d.equals(single())?mode(d):"连接已变化 · 请重新识别");
                info.setText(status);
                controls();
            });
        });
    }

    @Override protected void onResume() { super.onResume(); foreground=true; }
    @Override protected void onPause() { foreground=false; super.onPause(); }

    private void confirmEntry() {
        UsbDevice expected=single();
        if (expected==null || busy || expected.getProductId()!=0x1101) return;
        new AlertDialog.Builder(this).setTitle("可能长时间无法开机")
            .setMessage("PA02 没有已验证的 ADFU 退出方法，拔线和长按电源可能无效，可能需要等待电量耗尽或送修。本操作会改变设备模式。\n\n先备份重要文件、结束传输并安全弹出所有 ACTIONS 卷。只连接已测的 32 GB PA02。")
            .setNegativeButton("取消",null)
            .setPositiveButton("查看最后确认",(dialog,which)->{
                EditText input=new EditText(this);
                input.setHint("PA02 ADFU");
                input.setSingleLine();
                new AlertDialog.Builder(this).setTitle("仅尝试一次")
                    .setMessage("我已安全弹出所有卷并接受无法退出的风险。输入 PA02 ADFU 后点击重启。请保持应用在前台。")
                    .setView(input).setNegativeButton("取消",null)
                    .setPositiveButton("重启播放器",(a,b)->{
                        if ("PA02 ADFU".equals(input.getText().toString().trim()))
                            action(expected,true);
                        else info.setText("输入不匹配，未执行切换");
                    }).show();
            }).show();
    }

    private void confirmChip() {
        UsbDevice d=single();
        if (d==null || d.getProductId()!=0x10d6 || busy) return;
        new AlertDialog.Builder(this).setTitle("确认仍是刚才的 PA02")
            .setMessage("10D6:10D6 可能被其他设备共用。仅查询一次 18 字节芯片信息，不上传或运行程序，不复位。")
            .setNegativeButton("取消",null)
            .setPositiveButton("读取信息",(dialog,which)->action(d,false)).show();
    }

    private void action(UsbDevice expected,boolean reboot) {
        UsbDevice d=single();
        SharedPreferences prefs=getSharedPreferences("probe",0);
        if (busy || !foreground || !expected.equals(d) || !usb.hasPermission(d) ||
            usb.getDeviceList().size()!=1 || prefs.getBoolean("attempt",false)==reboot ||
            d.getProductId()!=(reboot?0x1101:0x10d6)) {
            info.setText("状态变化，已取消"); return;
        }
        busy=true;
        controls();
        info.setText(reboot?"校验设备及弹出状态，随后尝试一次重启…":"正在读取芯片信息…");
        worker.execute(()->{
            String header=new Date()+"  "+mode(d)+"\n";
            Probe p=null;
            UsbDeviceConnection c=null;
            String outcome;
            try {
                if (!foreground || !d.equals(single()) || usb.getDeviceList().size()!=1)
                    throw new IOException("连接或前台状态变化");
                header=summary(d);
                c=usb.openDevice(d);
                if (c==null) throw new IOException("USB 打开失败");
                p=new Probe(d,c);
                byte[] raw=c.getRawDescriptors();
                if (raw!=null) p.line("raw descriptors\n"+Probe.hex(raw,raw.length));
                outcome=reboot?p.enter(this):p.chipInfo();
            } catch (Exception e) { outcome="操作中止或连接断开 · "+e; }
            finally { if (c!=null) c.close(); }
            String trace=header+(p==null?"":p.log.toString())+outcome+"\n";
            if (!reboot) trace+=prefs.getString("trace","");
            if (trace.length()>32000) trace=trace.substring(0,32000);
            prefs.edit().putString("trace",trace).commit();
            if (reboot && p!=null && p.attempted) {
                runOnUiThread(()->info.setText("正在观察 USB 重新枚举，最多 15 秒。请勿再次切换。"));
                for (int i=0;i<60;i++) {
                    SystemClock.sleep(250);
                    UsbDevice now=single();
                    if (now!=null && now.getProductId()==0x10d6) break;
                }
                UsbDevice now=single();
                outcome=now!=null && now.getProductId()==0x10d6?
                    "检测到 10D6:10D6 · 请授权后手动读取芯片信息":
                    "未确认 ADFU。请勿重复切换，导出本次记录。";
                trace+=outcome+"\n";
                prefs.edit().putString("trace",trace).commit();
            }
            final String result=outcome, data=trace;
            runOnUiThread(()->{
                if (isDestroyed()) return;
                busy=false;
                current=data;
                report.setText(data);
                UsbDevice now=single();
                state.setText(now==null?"未发现唯一匹配设备":mode(now));
                info.setText(result);
                controls();
                if (now!=null && now.getProductId()==0x10d6 && !usb.hasPermission(now)) refresh(true);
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
