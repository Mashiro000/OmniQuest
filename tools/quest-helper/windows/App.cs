using System;
using System.Drawing;
using System.Threading.Tasks;
using System.Windows.Forms;

class Helper : Form {
    readonly Bridge bridge = new Bridge();
    readonly Timer timer = new Timer { Interval = 2000 };
    readonly Color cyan = Color.FromArgb(103, 232, 249);
    readonly Color navy = Color.FromArgb(15, 23, 42);
    Label state, hint, status;
    Button install, stop, remove;
    Device device;
    bool busy, scanning;

    Label Line(string text, int x, int y, int w, int h, float size, Color color, bool bold = false) {
        var line = new Label { Text = text, Location = new Point(x,y), Size = new Size(w,h),
            Font = new Font("Microsoft YaHei UI", size, bold ? FontStyle.Bold : FontStyle.Regular, GraphicsUnit.Pixel),
            ForeColor = color, TextAlign = ContentAlignment.MiddleLeft, AutoEllipsis = true };
        Controls.Add(line);
        return line;
    }
    Button ActionButton(string text, int x, int y, int w, Color bg, string action) {
        var button = new Button { Text = text, FlatStyle = FlatStyle.Flat,
            BackColor = bg, ForeColor = bg == cyan ? navy : Color.White,
            Location = new Point(x,y), Size = new Size(w,50), Enabled = false,
            Font = new Font("Microsoft YaHei UI", 16, FontStyle.Bold, GraphicsUnit.Pixel) };
        button.FlatAppearance.BorderSize = 0;
        button.Click += (s,e) => Act(action);
        Controls.Add(button);
        return button;
    }
    Helper() {
        Text = "OmniQuest 安装卸载助手";
        Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        StartPosition = FormStartPosition.CenterScreen;
        FormBorderStyle = FormBorderStyle.FixedSingle;
        MaximizeBox = false;
        BackColor = navy;
        ClientSize = new Size(526,445);
        AutoScaleDimensions = new SizeF(96,96);
        AutoScaleMode = AutoScaleMode.Dpi;
        Line("META QUEST    /    USB", 27,19,468,23,13,cyan,true);
        Line(Text, 25,44,480,40,25,Color.White,true);
        state = Line("正在寻找 Quest…", 28,104,470,27,17,cyan,true);
        hint = Line("", 28,133,470,48,14,Color.LightSteelBlue);
        install = ActionButton("安装 / 更新至最新版",28,194,470,cyan,"install");
        stop = ActionButton("强制停止",28,257,229,Color.FromArgb(52,68,91),"stop");
        remove = ActionButton("卸载 OmniQuest",269,257,229,Color.FromArgb(164,48,59),"remove");
        Line("点击失灵时可先强制停止，保留数据。卸载会清除正式版应用数据。",28,316,470,40,13,Color.LightSteelBlue);
        status = Line("首次连接请戴上头显，允许 USB 调试。",28,365,470,62,14,Color.White);
        timer.Tick += (s,e) => Scan();
        Shown += (s,e) => { Scan(); timer.Start(); };
        FormClosing += (s,e) => { if (busy && e.CloseReason == CloseReason.UserClosing) {
            e.Cancel = MessageBox.Show("操作尚未结束，确定退出？",Text,MessageBoxButtons.YesNo,
                MessageBoxIcon.Warning,MessageBoxDefaultButton.Button2) != DialogResult.Yes;
        }};
    }
    void Buttons() {
        install.Enabled = !busy && device != null;
        remove.Enabled = stop.Enabled = install.Enabled && device.Installed;
    }
    async void Scan() {
        if (scanning || busy || IsDisposed) return;
        scanning = true;
        try {
            device = await Task.Run(() => bridge.Detect());
            state.Text = device.Model + "  ·  USB 已连接";
            hint.Text = device.Installed ? "已安装 OmniQuest 正式版" : "未安装 OmniQuest 正式版";
        } catch (Exception ex) {
            device = null;
            state.Text = "等待连接";
            hint.Text = ex.Message;
        } finally { scanning = false; Buttons(); }
    }
    async void Act(string action) {
        var target = device;
        if (busy || target == null) return;
        if (action == "remove" && MessageBox.Show(this, "将从 " + target.Model +
            " 卸载 OmniQuest 正式版并清除它的应用数据。确定卸载？", Text,
            MessageBoxButtons.YesNo,MessageBoxIcon.Warning,MessageBoxDefaultButton.Button2) != DialogResult.Yes) return;
        busy = true;
        Buttons();
        status.Text = action == "install" ? "正在查询 GitHub 最新正式版…" : "正在处理，请保持连接…";
        try {
            status.Text = await Task.Run(() => action == "install" ?
                bridge.Latest(target, text => BeginInvoke((Action)(() => status.Text = text))) :
                bridge.Perform(action,target));
        } catch (Exception ex) { status.Text = ex.Message; }
        finally { busy = false; device = null; Buttons(); Scan(); }
    }
    [STAThread] static void Main() {
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        try { Application.Run(new Helper()); }
        catch (Exception ex) { MessageBox.Show(ex.Message, "OmniQuest 安装卸载助手"); }
    }
}
