# PA02 Toolbox

酷狗 PA02 的 Android USB 诊断工具。**0.1.0 在 Android 12 实机读到了描述符，普通接口申请失败。0.1.1 在同一台 PA02 上已验证临时接管及 LUN 0 INQUIRY。0.1.2 已在同一台 PA02 上完成双逻辑单元容量查询。** 目前没有可安装到播放器的 Rockbox 固件。

## 在手机上使用

1. 从 [预发布版本](https://github.com/GoogleEdge/rockbox-pa02/releases) 下载 PA02-Toolbox.apk，安装在支持 USB Host 的 Android 6.0 或更新系统。各次构建的签名不同，更新前请导出报告并卸载旧版。
2. 打开正常开机的 PA02，通过 OTG 连接。允许 USB 访问。应用会自动获取描述符，未响应时点「重新识别并读取描述符」。
3. 先结束文件传输。确定连接的是 PA02 后点击「只读查询」，确认一次。若提示接口占用，尝试在系统中安全弹出对应的存储卷。如果设备随之消失，保留已有报告即可。保持连接且确认全部 ACTIONS 卷已安全弹出后，可点「弹出后临时接管」确认一次。未弹出时断开驱动可能损坏文件。查询后系统可能重新挂载，拔线前请再次检查。
4. 查看结果，安全移除播放器后将 TXT 导出到手机本地。分享前检查报告中的 USB 标识和字符串。无需 Root，无网络权限，不会自动上传。

### 0.2.0 实验功能 · ADFU 重启

**PA02 退出方式未验证，可能长时间无法开机，甚至需要维修。不能接受此风险请勿切换。** 拔线或长按可能无效。上游记录了部分设备需要等待电池耗尽，另一个型号的软件复位仍然回到 ADFU。没有可靠的 PA02 退出指令。应用不提供强制复位、RAM 上传、程序执行或 Flash 写入。

先备份个人文件。只连接已测 32 GB PA02，安全弹出所有 ACTIONS 卷。保持 OTG 和应用前台，点「实验 · 重启到 ADFU」并按提示确认。程序比对普通模式描述符、INQUIRY 和 LUN 0 容量，校验 ACTIONSUSBD 握手后才请求重启。校验有助于排除误选，不能证明兼容性。每次安装最多发出一次重启请求。不要为了重试清除应用数据或重装。

等候 15 秒。若出现 10D6:10D6，请授权新设备，确认仍为同一播放器后才手动点「ADFU · 读取芯片信息」。该按钮只尝试读取 18 字节信息。CADFUD 标记和型号映射只是上游推测。自动识别不会发送厂商指令。实验日志保存在应用私有目录，导出到手机后再卸载。若无响应或返回错误，停止操作并导出日志。黑屏或断连均不能证明已进入 ADFU。

依据 [上游模式切换与信息查询](https://github.com/ilyakurdyukov/actions_flash/blob/aad4d7cccf71affffb7d9b33e5b33bb6901f2167/actions_dump.c#L1105-L1179)。[上游退出风险](https://github.com/ilyakurdyukov/actions_flash#readme) 与 [其他机型记录](https://github.com/zanzipanzi/atj2157-player-toolkit/blob/main/docs/technical-notes.md)。

### 普通只读查询范围

- 仅将 10D6:1101 标记为候选。要求设备类 00、唯一配置 1、唯一接口 0 / alt 0、08/05/50、两个 512 字节 Bulk 端点 81 和 02。其他情况不发 Bulk。10D6:10D6 单独处理，见上文。
- 输出 Android getRawDescriptors() 返回的完整字节流及配置摘要。另读语言表与厂商、产品、配置和接口字符串（最多八种语言）。跳过序列号字符串。操作系统可能过滤描述符，未枚举 BOS 等可选描述符。
- 默认仅用 claimInterface(false)。兼容按钮在普通申请失败、用户确认弹出、两次检查安卓可见的外置卷均无活动后，才尝试一次 claimInterface(true)，可能临时分离内核驱动。需要 Android 7+。系统卷列表不能证明所有写入已完成，手机中的其他 SD 卡也可能使检查拒绝接管。普通查询唯一 Bulk OUT 是 31 字节 BOT CBW，tag 1，LUN 0，数据方向 IN，CDB 为 12 00 00 00 24 00。接收 36 字节和 13 字节 CSW，核验签名、tag、剩余长度与状态。无重试、复位、扇区访问、厂商指令或自定义命令入口。
- 只把明确出现的 ATJ 型号字符串列作线索。共享 USB ID、产品字符串及容量均不足以确认芯片。应用无法控制安卓挂载卷时系统自身的文件操作。
- 32 GB 是存储容量。主控、RAM、屏幕、按键控制器、音频电路、恢复方法与双启动可行性均待确认。

## 上游证据

| 查阅版本 | 可用于本项目的结论 |
| --- | --- |
| [ilyakurdyukov/actions_flash](https://github.com/ilyakurdyukov/actions_flash/blob/aad4d7cccf71affffb7d9b33e5b33bb6901f2167/actions_dump.c#L1081-L1104) | 普通存储模式 inquiry 的封包依据。README 记载部分设备断开 USB 后仍停留在 ADFU，软件电源键不保证能重启。 |
| [kilicdev/actions_flash](https://github.com/kilicdev/actions_flash/blob/007efc82eccdf40f096d33310340d1763f70f531/actions_dump.c) | inquiry 与前者一致。项目区分 2127 MIPS 与 2157 ARM，adfu_info 的型号推断属于另一模式，不能用于普通存储接口。 |
| [nfd/atj2127decrypt](https://github.com/nfd/atj2127decrypt/blob/a4454cb205ff3f38061040394d78b0ad5b0235bd/decrypt/decrypt.c) | Clip Sport 等样本的解密及 AFI 目录提取，另有 FWIMAGE 提取代码。README 标明 MBREC 解码存在问题。 |
| [Suber/PD196_ATJ2127](https://github.com/Suber/PD196_ATJ2127/blob/b964feb76a7890a0ee32db188689da3254b724f9/case/ap/ap_tools/menu_callback_autoupgrade_tools.c#L166-L188) | DISK_C 根目录按 Unicode 和短文件名查找 UPGRADE.HEX。[升级代码](https://github.com/Suber/PD196_ATJ2127/blob/b964feb76a7890a0ee32db188689da3254b724f9/case/ap/ap_upgrade/upgrade_firmware.c#L213) 检查 LFI 头与条目校验和。不能推断 PA02 的盘符、文件名或签名策略。 |
| [averagenative/mechen-m30-firmware](https://github.com/averagenative/mechen-m30-firmware/blob/16eeeb41a02530fee0d1aad83023364dd13e62dd/tools/fwu_repack.py) | MECHEN_M30.HEX 使用 FWU 封装，重打包依赖原文件的加密块及会话密钥。相同 USB ID 不能说明固件通用。 |
| [Rockbox](https://github.com/Rockbox/rockbox/blob/c144658df1eb5dbd57ae9f5fadab6c82aaa1f116/utils/atj2137/atjboottool/fwu.c#L986) | atjboottool 包含 2127 解密分支，支持分析 FWU、AFI、FW。其邻近的 ATJ213x 启动代码和 E150 的 10D6:FF96 恢复流程不能直接移植到 PA02。 |

没有 PA02 原厂包，无法确认 UPGRADE.HEX、BTUPG.HEX 或其他名称。请勿放入探测文件或其他型号固件。先核实恢复退出条件、原厂备份与恢复路径，之后再评估 RAM 启动。

## 构建

JDK 17、Android SDK Platform 35、Build Tools 35.0.0、zip。设置 ANDROID_HOME，运行 bash build.sh。输出在 out/，含 APK、SHA256SUMS 和签名验证记录。临时私钥随构建结束删除。

### 0.1.2 可选存储探测

安全弹出所有 ACTIONS 卷后，按「弹出后探测存储」。兼容接管沿用 0.1.1 的检查。根据 [USB BOT §3.2](https://www.usb.org/sites/default/files/usbmassbulk_10.pdf) 查询最大 LUN，仅对实际报告的前两个逻辑单元发出 INQUIRY，对在线直接访问设备执行 [READ CAPACITY(10)](https://github.com/torvalds/linux/blob/master/drivers/scsi/sd.c)（25h，8 字节响应）。校验失败即停止，不复位。容量是 USB 公开的逻辑容量，不能据此确定物理介质、RAM、固件位置或芯片。若未取得合法最大 LUN，不猜测单元数量。

PA02 的 INQUIRY 厂商为 ACTIONS，产品为 USB DISK FOB 2.0，修订字段为 30 00 30 30。[另一台 ATJ2157 播放器](https://github.com/zanzipanzi/atj2157-player-toolkit/blob/main/docs/technical-notes.md) 同样使用此产品字符串。禁止以它作为 CPU 架构判断依据。

### 实机记录 · 32 GB PA02 配 8 GB TF 卡

GET MAX LUN 返回 01。两个 INQUIRY 和两个 READ CAPACITY(10) 的 CSW 均成功，接口正常释放。两个设备标识相同，下表依据容量推定用途。

| LUN | 推定用途 | 末块 LBA | 每块字节 | 总块数 | GiB |
| --- | --- | --- | ---: | ---: | ---: |
| 0 | 机身用户存储 | 0x01F1BFFF | 1024 | 32,620,544 | 31.109375 |
| 1 | TF 卡 | 0x00EE3FFF | 512 | 15,613,952 | 7.4453125 |

后续解析应逐个 LUN 读取块大小，按 (末块 LBA + 1) × 块大小计算字节数。不能固定为 512 字节，也不能把机身用户存储镜像当成原厂固件备份。未验证 ADFU 退出方式。
