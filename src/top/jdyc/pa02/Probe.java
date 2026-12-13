package top.jdyc.pa02;

import android.hardware.usb.*;
import android.os.SystemClock;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.content.Context;
import java.nio.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

final class Probe {
    final StringBuilder log = new StringBuilder();
    private final long start = SystemClock.elapsedRealtime();
    private final Set<String> clues = new LinkedHashSet<>();
    private final UsbDeviceConnection connection;
    private final UsbDevice device;

    Probe(UsbDevice d, UsbDeviceConnection c) {
        device = d;
        connection = c;
    }

    void line(String s) {
        log.append('+').append(SystemClock.elapsedRealtime()-start).append(" ms  ").append(s).append('\n');
    }

    static String hex(byte[] data, int length) {
        StringBuilder b = new StringBuilder();
        for (int i=0; i<length; i++) {
            if (i>0) b.append(i%16==0 ? "\n" : " ");
            b.append(String.format(Locale.US,"%02X", data[i]&255));
        }
        return b.toString();
    }

    void identify(String s) {
        Matcher m = Pattern.compile("(?i)\\bATJ[ -]?\\d{4}[A-Z]?\\b").matcher(s);
        while (m.find()) clues.add(m.group());
    }

    String result() {
        return clues.isEmpty() ? "未发现明确 ATJ 型号，主控未知" :
            "设备自报线索 " + clues + "，芯片仍待核实";
    }

    // USB standard GET_DESCRIPTOR(String) only. Never request the serial string.
    byte[] stringDescriptor(int index, int lang) {
        byte[] b = new byte[255];
        int n = connection.controlTransfer(0x80, 6, 0x300 | index, lang, b, b.length, 1500);
        line("GET_DESCRIPTOR STRING #" + index + " lang=" + lang + " n=" + n + "\n" + hex(b,n));
        if (n<4 || b[1]!=3 || (b[0]&255)!=n || (n&1)!=0) return null;
        return Arrays.copyOf(b,n);
    }

    void descriptors() {
        byte[] raw = connection.getRawDescriptors();
        if (raw==null || raw.length<18) {
            line("Android 未返回完整设备描述符");
            return;
        }
        line("Android raw descriptors (" + raw.length + " B)\n" + hex(raw,raw.length));
        Set<Integer> ids = new TreeSet<>();
        for (int p=0; p+1<raw.length;) {
            int size=raw[p]&255, type=raw[p+1]&255;
            if (size<2 || p+size>raw.length) { line("描述符截断 @" + p); break; }
            int field = type==2 ? 6 : type==4 ? 8 : -1;
            if (field>=0 && field<size) ids.add(raw[p+field]&255);
            p+=size;
        }
        ids.add(raw[14]&255);
        ids.add(raw[15]&255);
        ids.remove(0);
        ids.remove(raw[16]&255);
        line("iSerialNumber 索引 " + (raw[16]&255) + "，省略序列号内容");
        byte[] langs=stringDescriptor(0,0);
        if (langs==null) return;
        for (int p=2; p+1<langs.length && p<=16; p+=2) {
            int lang=(langs[p]&255) | ((langs[p+1]&255)<<8);
            for (int i:ids) {
                byte[] b=stringDescriptor(i,lang);
                if (b!=null) {
                    String s=new String(b,2,b.length-2,StandardCharsets.UTF_16LE).replaceAll("\\p{Cntrl}", " ");
                    line("STRING #" + i + " " + s);
                    identify(s);
                }
            }
        }
    }

    static UsbInterface match(UsbDevice d) {
        if (d.getVendorId()!=0x10d6 || d.getProductId()!=0x1101 ||
            d.getDeviceClass()!=0 || d.getConfigurationCount()!=1 ||
            d.getConfiguration(0).getId()!=1 || d.getInterfaceCount()!=1) return null;
        UsbInterface f=d.getInterface(0);
        if (f.getId()!=0 || f.getAlternateSetting()!=0 || f.getInterfaceClass()!=8 ||
            f.getInterfaceSubclass()!=5 || f.getInterfaceProtocol()!=80 || f.getEndpointCount()!=2) return null;
        int mask=0;
        for (int i=0;i<2;i++) {
            UsbEndpoint e=f.getEndpoint(i);
            if (e.getType()!=2 || e.getMaxPacketSize()!=512) return null;
            if (e.getAddress()==0x81) mask|=1;
            if (e.getAddress()==2) mask|=2;
        }
        return mask==3 ? f : null;
    }

    private int transfer(UsbEndpoint ep, byte[] data) {
        boolean in=ep.getDirection()==UsbConstants.USB_DIR_IN;
        String endpoint=String.format(Locale.US,"%s %02X",in?"IN":"OUT",ep.getAddress());
        if (!in) line(endpoint+" CBW\n"+hex(data,data.length));
        int n=connection.bulkTransfer(ep,data,data.length,3000);
        line(endpoint+" n="+n+"/"+data.length+(in?"\n"+hex(data,n):""));
        return n;
    }

    // A volume is not necessarily identifiable as the player. Fail closed on
    // any other visible non-primary volume that may still have active I/O.
    private boolean volumesIdle(Context ctx) {
        if (Build.VERSION.SDK_INT<24) return false;
        StorageManager sm=ctx.getSystemService(StorageManager.class);
        if (sm==null) return false;
        boolean primary=false, idle=true;
        for (StorageVolume v:sm.getStorageVolumes()) {
            String state=v.getState();
            line("volume primary="+v.isPrimary()+" removable="+v.isRemovable()+" state="+state);
            if (v.isPrimary() && !v.isRemovable()) {
                primary=true;
                continue;
            }
            if (!Environment.MEDIA_UNMOUNTED.equals(state) &&
                !Environment.MEDIA_REMOVED.equals(state)) idle=false;
        }
        return primary && idle;
    }

    String inquiry(Context ctx,boolean takeover,boolean layout) {
        UsbInterface f=match(device);
        if (f==null) return "接口不匹配，禁止 Bulk";
        boolean claimed=connection.claimInterface(f,false);
        line("claimInterface(0, false)="+claimed);
        if (!claimed) {
            if (!takeover) return "接口占用或受限。全部安全弹出后可选择临时接管。";
            UsbManager manager=ctx.getSystemService(UsbManager.class);
            for (int attempt=0;attempt<2;attempt++) {
                if (attempt==1) SystemClock.sleep(1200);
                if (!volumesIdle(ctx)) return "存在活动外置卷或状态不明，已取消接管。请导出日志。";
                UsbDevice now=manager.getDeviceList().get(device.getDeviceName());
                if (now==null || match(now)==null || !manager.hasPermission(now))
                    return "设备或权限变化，已取消接管";
            }
            claimed=connection.claimInterface(f,true);
            line("claimInterface(0, true)="+claimed);
            if (!claimed) return "系统未允许接管，未发送 Bulk。请导出日志。";
        }
        try {
            int i=f.getEndpoint(0).getAddress()==0x81?0:1;
            UsbEndpoint in=f.getEndpoint(i), out=f.getEndpoint(1-i);
            if (layout) return storageLayout(in,out,f);
            return "INQUIRY 成功 · 厂商 / 产品 / 修订版\n"+identity(command(in,out,0,false));
        } catch (java.io.IOException e) {
            return "探测已停止 · "+e.getMessage()+"，请保留通信记录";
        } finally {
            line("releaseInterface="+connection.releaseInterface(f));
        }
    }
    private int tag;
    private byte[] command(UsbEndpoint in,UsbEndpoint out,int lun,boolean capacity)
            throws java.io.IOException {
        if (lun<0 || lun>1) throw new java.io.IOException("LUN 超出范围");
        int length=capacity?8:36;
        line("LUN "+lun+(capacity?" READ CAPACITY(10)":" INQUIRY"));
        ByteBuffer cbw=ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN);
        cbw.putInt(0x43425355).putInt(++tag).putInt(length);
        cbw.put((byte)0x80).put((byte)lun);
        // Fixed CDBs only. Padding in the 16-byte command field stays zero.
        if (capacity) cbw.put((byte)10).put((byte)0x25);
        else cbw.put(new byte[]{6,0x12,0,0,0,36,0});
        if (transfer(out,cbw.array())!=31) throw new java.io.IOException("CBW 发送失败");
        // Allow a device to return a 13-byte failure CSW without a data phase.
        byte[] data=new byte[Math.max(13,length)], status=new byte[13];
        int n=transfer(in,data);
        if (n<0) throw new java.io.IOException("数据读取失败或超时");
        if (n==13 && ByteBuffer.wrap(data).getInt()==0x55534253)
            throw new java.io.IOException("设备直接返回 CSW，缺少数据");
        if (transfer(in,status)!=13) throw new java.io.IOException("CSW 缺失或长度错误");
        ByteBuffer csw=ByteBuffer.wrap(status).order(ByteOrder.LITTLE_ENDIAN);
        if (csw.getInt()!=0x53425355 || csw.getInt()!=tag || csw.getInt()!=0 ||
            csw.get()!=0 || n!=length || (!capacity && (data[4]&255)<31))
            throw new java.io.IOException("数据或状态校验失败");
        return Arrays.copyOf(data,length);
    }

    private String identity(byte[] data) {
        String fields="";
        for (int[] field:new int[][]{{8,8},{16,16},{32,4}}) {
            String value=new String(data,field[0],field[1],StandardCharsets.US_ASCII)
                .replaceAll("[^ -~]"," ").trim();
            identify(value);
            fields+=" / "+value;
        }
        return fields.substring(3);
    }

    private String storageLayout(UsbEndpoint in,UsbEndpoint out,UsbInterface f)
            throws java.io.IOException {
        // USB Mass Storage Bulk-Only Transport, section 3.2.
        byte[] response=new byte[1];
        int n=connection.controlTransfer(0xa1,0xfe,0,f.getId(),response,1,2000);
        line("GET_MAX_LUN A1 FE 0000 0000 0001 n="+n+" "+hex(response,n));
        int last=response[0]&255;
        if (n!=1 || last>15) return "未取得有效最大 LUN，未继续探测";
        String result="设备报告 "+(last+1)+" 个逻辑单元"+(last>1?"（仅探测前两个）":"");
        line(result);
        boolean[] disk=new boolean[2];
        for (int lun=0;lun<=Math.min(1,last);lun++) {
            byte[] data=command(in,out,lun,false);
            disk[lun]=data[0]==0;
            String desc="LUN "+lun+" · "+identity(data)+(disk[lun]?"":" · 非在线磁盘，跳过容量");
            line(desc);
            result+="\n"+desc;
        }
        for (int lun=0;lun<=Math.min(1,last);lun++) {
            if (!disk[lun]) continue;
            ByteBuffer data=ByteBuffer.wrap(command(in,out,lun,true)).order(ByteOrder.BIG_ENDIAN);
            long end=data.getInt()&0xffffffffL;
            long block=data.getInt()&0xffffffffL;
            if (end==0xffffffffL || block<512 || block>65536 || (block&(block-1))!=0)
                throw new java.io.IOException("容量超出支持范围或块大小异常");
            long bytes=(end+1)*block;
            String desc=String.format(Locale.US,"LUN %d · %.3f GB · %d B × %d",lun,bytes/1e9,block,end+1);
            line(desc+" = "+bytes+" bytes");
            result+="\n"+desc;
        }
        return result;
    }
    // actions_dump.c adfu_reboot/adfu_info. No arbitrary CDB or data-out phase.
    private enum Request {
        SIGNATURE(11,3), REBOOT(2,4), INFO(18,0);
        final int length, token;
        Request(int n,int t) { length=n; token=t; }
    }

    private byte[] exchange(UsbEndpoint in, UsbEndpoint out, Request r) throws IOException {
        line("Actions "+r.name());
        ByteBuffer cbw=ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN);
        cbw.putInt(0x43425355).putInt(r.token).putInt(r.length);
        cbw.put((byte)0x80).put((byte)0).put((byte)16);
        if (r==Request.REBOOT) cbw.put((byte)0xcb).put((byte)0x21);
        else cbw.put((byte)0xcc);
        cbw.put(22,(byte)r.length);
        if (transfer(out,cbw.array())!=31) throw new IOException("CBW 传输失败");
        byte[] reply=new byte[r.length], status=new byte[13];
        if (transfer(in,reply)!=r.length) throw new IOException("返回长度异常或设备已断开");
        if (transfer(in,status)!=13) throw new IOException("未收到完整 CSW");
        ByteBuffer b=ByteBuffer.wrap(status).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt()!=0x53425355 || b.getInt()!=r.token || b.getInt()!=0 || b.get()!=0)
            throw new IOException("CSW 校验失败");
        return reply;
    }

    private void checkNormal(Context ctx) throws IOException {
        UsbManager m=ctx.getSystemService(UsbManager.class);
        UsbDevice now=m.getDeviceList().get(device.getDeviceName());
        if (now==null || m.getDeviceList().size()!=1 || match(now)==null ||
            !m.hasPermission(now) || !volumesIdle(ctx))
            throw new IOException("连接变化、存在其他 USB 设备或存储卷未安全弹出");
    }

    boolean attempted;
    String enter(Context ctx) throws IOException {
        UsbInterface f=match(device);
        if (f==null || Build.VERSION.SDK_INT<24 ||
            !"ACTIONS".equals(device.getManufacturerName()) ||
            !"HS USB FlashDisk".equals(device.getProductName()) ||
            !"1.00".equals(device.getVersion()))
            throw new IOException("普通模式设备特征不匹配");
        checkNormal(ctx);
        SystemClock.sleep(1200);
        checkNormal(ctx);
        boolean ok=connection.claimInterface(f,false);
        line("claimInterface(false)="+ok);
        if (!ok) {
            checkNormal(ctx);
            if (!connection.claimInterface(f,true)) throw new IOException("临时接管失败");
            line("claimInterface(true)=true");
        }
        try {
            int i=f.getEndpoint(0).getAddress()==0x81?0:1;
            UsbEndpoint in=f.getEndpoint(i), out=f.getEndpoint(1-i);
            byte[] id=command(in,out,0,false);
            if (!Arrays.equals(Arrays.copyOfRange(id,8,36),
                    "ACTIONS USB DISK FOB 2.00\00000".getBytes(StandardCharsets.US_ASCII)) || id[0]!=0)
                throw new IOException("与 PA02 实测 INQUIRY 不一致");
            // Only proceed on the known internal LUN 0 geometry.
            // Reuse the standard capacity command, so the next BOT tags advance by one.
            byte[] cap=command(in,out,0,true);
            if (!Arrays.equals(cap,new byte[]{1,(byte)0xf1,(byte)0xbf,(byte)0xff,0,0,4,0}))
                throw new IOException("机身容量与本机记录不符");
            byte[] signature=exchange(in,out,Request.SIGNATURE);
            if (!Arrays.equals(signature,"ACTIONSUSBD".getBytes(StandardCharsets.US_ASCII)))
                throw new IOException("ACTIONSUSBD 握手不匹配");
            checkNormal(ctx);
            if (!(ctx instanceof Main) || !((Main)ctx).foreground)
                throw new IOException("应用已离开前台");
            synchronized (Probe.class) {
                android.content.SharedPreferences prefs=ctx.getSharedPreferences("probe",0);
                if (prefs.getBoolean("attempt",false) ||
                    !prefs.edit().putBoolean("attempt",true)
                        .putString("trace",log.toString()+"准备切换，尚未确认结果").commit())
                    throw new IOException("已尝试或无法保存单次尝试标记");
            }
            attempted=true;
            byte[] ack=exchange(in,out,Request.REBOOT);
            if (!Arrays.equals(ack,new byte[]{-1,0})) throw new IOException("重启响应异常");
            return "收到重启应答，等待 USB 重新枚举";
        } finally {
            line("releaseInterface="+connection.releaseInterface(f));
        }
    }

    String chipInfo() throws IOException {
        if (device.getVendorId()!=0x10d6 || device.getProductId()!=0x10d6 ||
            device.getConfigurationCount()!=1 || device.getInterfaceCount()!=1)
            throw new IOException("不是预期的 ADFU 接口");
        UsbInterface f=device.getInterface(0);
        UsbEndpoint in=null, out=null;
        if (f.getId()!=0 || f.getAlternateSetting()!=0 || f.getEndpointCount()!=2)
            throw new IOException("ADFU 接口布局未知");
        for (int i=0;i<2;i++) {
            UsbEndpoint e=f.getEndpoint(i);
            if (e.getType()!=UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
            if (e.getDirection()==UsbConstants.USB_DIR_IN) in=e;
            else out=e;
        }
        if (in==null || out==null || !connection.claimInterface(f,false))
            throw new IOException("ADFU 无法独占或端点不匹配，未强制接管");
        try {
            byte[] data=exchange(in,out,Request.INFO);
            if (!Arrays.equals(Arrays.copyOf(data,7),new byte[]{0,'C','A','D','F','U','D'}))
                throw new IOException("未匹配 CADFUD，不能判定型号");
            int chip=((data[7]&255)<<8)|(data[8]&255);
            String guess=chip==0x10d6?"ATJ2127":chip==0x3051?"ATJ2157":"未知";
            return String.format(Locale.US,"CADFUD · %04X · 上游推测 %s，待交叉验证",chip,guess);
        } finally {
            line("releaseInterface="+connection.releaseInterface(f));
        }
    }
}
