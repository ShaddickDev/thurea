// Thurea tray app for Windows (C# 5 / .NET Framework 4.8, compiled on the PC by Windows' own
// csc.exe, so nothing extra is installed). The Windows counterpart of Thurea's Omarchy plugin
// and Linux tray:
//   * the tray icon shows whether this PC is protected (C:\ProgramData\Thurea\status.json,
//     written every 5 minutes by the "Thurea" task);
//   * the Thurea window: the logo draws itself, the verse of the day (NIV,
//     Biblica, used by permission), protection status, settings (appearance, updates) and credits;
//   * "Set up a phone": the Android setup QR code. A new or factory-reset phone scans it on its
//     Welcome screen, downloads Thurea from this PC (checked by SHA-256) and makes Thurea its
//     device owner. The download exists only while the window is open, at a random address;
//   * "Get Thurea on another device": a page on this PC offering Thurea for Android / Windows.
// Settings are shared with Thurea's other desktop apps: %APPDATA%\Thurea\prefs.json.
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;
using System.Windows.Forms;

namespace Thurea
{
    static class Program
    {
        [STAThread]
        static void Main(string[] args)
        {
            // Build check: ThureaTray.exe --qr-test TEXT OUT.png writes the QR code for TEXT.
            if (args.Length == 3 && args[0] == "--qr-test")
            {
                QrCode.Encode(Encoding.UTF8.GetBytes(args[1])).ToBitmap(4).Save(args[2], System.Drawing.Imaging.ImageFormat.Png);
                return;
            }
            // Build check: ThureaTray.exe --icon-test OUT.png draws the logo as the tray does.
            if (args.Length == 2 && args[0] == "--icon-test")
            {
                using (var b = Logo.Bitmap(256, 1f, false)) b.Save(args[1], System.Drawing.Imaging.ImageFormat.Png);
                return;
            }
            bool first;
            using (var m = new Mutex(true, "Local\\ThureaTray", out first))
            {
                bool keep = args.Contains("--keep-phone");
                if (!first)
                {
                    // Already running: ask it to open its window (unless this is the login start).
                    if (keep) TrayContext.Signal(true);
                    else if (!args.Contains("--startup")) TrayContext.Signal(false);
                    return;
                }
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);
                var ctx = new TrayContext(!args.Contains("--startup") && !keep);
                if (keep) ctx.ShowPhone(true);
                Application.Run(ctx);
            }
        }
    }

    // ── Shared data: status, verse of the day, settings ──

    static class Paths
    {
        public static readonly string Home = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Thurea");
        public static readonly string Data = Path.Combine(Home, "data");
        public static readonly string StatusFile = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "Thurea", "status.json");
        public static readonly string PrefsFile = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Thurea", "prefs.json");
        public static readonly string Apk = Path.Combine(Home, "android", "Thurea.apk");
        public static readonly string WinZip = Path.Combine(Home, "windows", "thurea-windows.zip");
        public static readonly string Credits = Path.Combine(Home, "CREDITS.md");
        public static readonly string License = Path.Combine(Home, "LICENSE");
    }

    static class Prefs
    {
        public static bool Get(string key)
        {
            try
            {
                var d = (Dictionary<string, object>)new JavaScriptSerializer().DeserializeObject(File.ReadAllText(Paths.PrefsFile));
                object v;
                if (d.TryGetValue(key, out v) && v is bool) return (bool)v;
            }
            catch (Exception) { }
            return true;   // verses and animation are on unless switched off
        }

        /// A setting with named values (theme, accent): the saved one, or the first (the default).
        public static string Choice(string key, string[] values)
        {
            try
            {
                var d = (Dictionary<string, object>)new JavaScriptSerializer().DeserializeObject(File.ReadAllText(Paths.PrefsFile));
                object v;
                if (d.TryGetValue(key, out v) && v is string && values.Contains((string)v)) return (string)v;
            }
            catch (Exception) { }
            return values[0];
        }

        public static void Set(string key, bool on) { Save(key, on); }
        public static void Set(string key, string value) { Save(key, value); }

        static void Save(string key, object value)
        {
            var d = new Dictionary<string, object>();
            try { d = (Dictionary<string, object>)new JavaScriptSerializer().DeserializeObject(File.ReadAllText(Paths.PrefsFile)); }
            catch (Exception) { }
            d[key] = value;
            Directory.CreateDirectory(Path.GetDirectoryName(Paths.PrefsFile));
            File.WriteAllText(Paths.PrefsFile, new JavaScriptSerializer().Serialize(d));
        }
    }

    static class Verses
    {
        // policy/verses.json (NIV, used by permission of Biblica): one verse per day, in order, the
        // same verse as on Thurea for Android and Linux.
        public static string[] Today()
        {
            try
            {
                var d = (Dictionary<string, object>)new JavaScriptSerializer().DeserializeObject(File.ReadAllText(Path.Combine(Paths.Data, "verses.json"), Encoding.UTF8));
                var list = (object[])d["verses"];
                long day = (long)(DateTime.Today - new DateTime(1970, 1, 1)).TotalDays;
                var v = (Dictionary<string, object>)list[(int)(((day % list.Length) + list.Length) % list.Length)];
                return new[] { (string)v["ref"], (string)v["text"], d.ContainsKey("abbreviation") ? (string)d["abbreviation"] : "NIV" };
            }
            catch (Exception) { return null; }
        }
    }

    class Status
    {
        public bool Ok, Known;
        public string Line = "Thurea: status unknown";
        public string Version = "";
        public DateTime At;

        public static Status Read()
        {
            var s = new Status();
            try
            {
                var d = (Dictionary<string, object>)new JavaScriptSerializer().DeserializeObject(File.ReadAllText(Paths.StatusFile).TrimStart('\uFEFF'));
                s.At = DateTime.Parse((string)d["at"]);
                if (d.ContainsKey("version") && d["version"] != null) s.Version = d["version"].ToString().Trim();
                object protectedValue;
                s.Ok = d.TryGetValue("protected", out protectedValue) && protectedValue is bool && (bool)protectedValue;
                s.Known = true;
                var age = DateTime.Now - s.At;
                if (age > TimeSpan.FromMinutes(15)) { s.Ok = false; s.Line = "Not checked for " + (int)age.TotalMinutes + " minutes"; }
                else s.Line = s.Ok ? "This computer is protected" : "Protection needs a look: Thurea is putting it back";
            }
            catch (Exception) { s.Line = "Thurea isn't reporting (is it installed?)"; }
            return s;
        }
    }

    // ── Thurea's setup codes, dressed up: rounded modules on a white card, round-cornered finder
    //    eyes in Thurea violet. The "Keep my phone" code also has the logo in a clear centre: it has
    //    High error correction (30%) and the centre hides under 9% of it, so it still scans. The
    //    "Reset phone" code is dense, so nothing covers it. Same drawing as the tray page
    //    (qrStyled in page.html) and the Omarchy panel (keepQr in Panel.qml). ──

    static class QrArt
    {
        static GraphicsPath Round(float x, float y, float w, float h, float r)
        {
            var p = new GraphicsPath();
            float d = r * 2;
            p.AddArc(x, y, d, d, 180, 90);
            p.AddArc(x + w - d, y, d, d, 270, 90);
            p.AddArc(x + w - d, y + h - d, d, d, 0, 90);
            p.AddArc(x, y + h - d, d, d, 90, 90);
            p.CloseFigure();
            return p;
        }

        public static Bitmap Draw(QrCode qr, int u, Color outside, bool logo)
        {
            var rows = new List<string>();
            for (int y = 0; y < qr.Size; y++)
            {
                var r = new StringBuilder(qr.Size);
                for (int x = 0; x < qr.Size; x++) r.Append(qr.Get(x, y) ? '1' : '0');
                rows.Add(r.ToString());
            }
            return Draw(rows, u, outside, logo);
        }

        // raw: the module rows (a quiet zone around them is trimmed off), as `thurea adopt-phone
        // --tray` sends them; u: pixels per module; outside: the colour behind the card's corners.
        public static Bitmap Draw(List<string> raw, int u, Color outside, bool logo)
        {
            int k = 0;
            while (k < raw.Count / 2 && raw[k].IndexOf('1') < 0) k++;
            int n = raw.Count - 2 * k, q = 3, size = (n + 2 * q) * u;
            int c = logo ? (int)Math.Floor(n * 0.27 + 0.5) | 1 : 0, c0 = (n - c) / 2;
            var bmp = new Bitmap(size, size);
            using (var g = Graphics.FromImage(bmp))
            using (var dark = new SolidBrush(Color.FromArgb(0x14, 0x17, 0x1C)))
            using (var violet = new SolidBrush(Color.FromArgb(0x4A, 0x32, 0xB8)))
            {
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.Clear(outside);
                using (var card = Round(0, 0, size, size, 2.4f * u)) g.FillPath(Brushes.White, card);
                for (int y = 0; y < n; y++)
                    for (int x = 0; x < n; x++)
                    {
                        if (raw[y + k][x + k] != '1') continue;
                        bool eye = (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7);
                        bool clear = x >= c0 && x < c0 + c && y >= c0 && y < c0 + c;
                        if (eye || clear) continue;
                        using (var m = Round((x + q + 0.06f) * u, (y + q + 0.06f) * u, 0.88f * u, 0.88f * u, 0.3f * u)) g.FillPath(dark, m);
                    }
                foreach (var at in new[] { new Point(0, 0), new Point(n - 7, 0), new Point(0, n - 7) })
                {
                    float ex = (at.X + q) * u, ey = (at.Y + q) * u;
                    using (var ring = Round(ex, ey, 7 * u, 7 * u, 2.1f * u))
                    using (var hole = Round(ex + u, ey + u, 5 * u, 5 * u, 1.3f * u))
                    {
                        ring.AddPath(hole, false);
                        ring.FillMode = FillMode.Alternate;
                        g.FillPath(violet, ring);
                    }
                    using (var dot = Round(ex + 2 * u, ey + 2 * u, 3 * u, 3 * u, 0.9f * u)) g.FillPath(violet, dot);
                }
                if (logo)
                {
                    float side = (c - 1.4f) * u, at0 = (q + c0 + 0.7f) * u;
                    Logo.Draw(g, new RectangleF(at0, at0, side, side), 1f, false);
                }
            }
            return bmp;
        }
    }

    // ── The logo: drawn here, and drawn a little at a time for the opening animation ──

    static class Logo
    {
        // Thurea's outline (logo units: x 31..77, y 27..82), as extension/icons/thurea.svg.
        public static readonly PointF[] Outline = Build();
        public static readonly PointF[] Check = { new PointF(43.5f, 54.5f), new PointF(51f, 62f), new PointF(65f, 47f) };

        static PointF[] Build()
        {
            var p = new List<PointF> { new PointF(54, 27), new PointF(77, 35.5f), new PointF(77, 52) };
            Cubic(p, new PointF(77, 52), new PointF(77, 66.5f), new PointF(67.5f, 76.5f), new PointF(54, 82));
            Cubic(p, new PointF(54, 82), new PointF(40.5f, 76.5f), new PointF(31, 66.5f), new PointF(31, 52));
            p.Add(new PointF(31, 35.5f)); p.Add(new PointF(54, 27));
            return p.ToArray();
        }

        static void Cubic(List<PointF> o, PointF a, PointF b, PointF c, PointF d)
        {
            for (int i = 1; i <= 24; i++)
            {
                float t = i / 24f, u = 1 - t;
                o.Add(new PointF(u * u * u * a.X + 3 * u * u * t * b.X + 3 * u * t * t * c.X + t * t * t * d.X,
                                 u * u * u * a.Y + 3 * u * u * t * b.Y + 3 * u * t * t * c.Y + t * t * t * d.Y));
            }
        }

        static float Length(PointF[] p)
        {
            float l = 0;
            for (int i = 1; i < p.Length; i++) l += (float)Math.Sqrt(Math.Pow(p[i].X - p[i - 1].X, 2) + Math.Pow(p[i].Y - p[i - 1].Y, 2));
            return l;
        }

        // The first t (0..1) of a polyline, by length.
        static PointF[] Trim(PointF[] p, float t)
        {
            if (t >= 1) return p;
            float want = Length(p) * Math.Max(0, t);
            var o = new List<PointF> { p[0] };
            for (int i = 1; i < p.Length; i++)
            {
                float d = (float)Math.Sqrt(Math.Pow(p[i].X - p[i - 1].X, 2) + Math.Pow(p[i].Y - p[i - 1].Y, 2));
                if (d >= want) { if (d > 0) o.Add(new PointF(p[i - 1].X + (p[i].X - p[i - 1].X) * want / d, p[i - 1].Y + (p[i].Y - p[i - 1].Y) * want / d)); break; }
                want -= d; o.Add(p[i]);
            }
            return o.ToArray();
        }

        static float Clamp(float x) { return Math.Max(0, Math.Min(1, x)); }
        static float Ease(float x) { return 1 - (float)Math.Pow(1 - x, 3); }

        // Timeline of 1400 ms: outline 0-900, fill 750-1150, check 1050-1400 (as on Android and Linux).
        public static void Draw(Graphics g, RectangleF box, float progress, bool warning)
        {
            Draw(g, box, progress, warning ? Color.FromArgb(0xE0, 0x8A, 0x1E) : Color.FromArgb(0x6A, 0x4B, 0xEA), warning ? Color.FromArgb(0x24, 0x1B, 0x3A) : Color.White, warning);
        }

        // In any two colours: the shield, and its tick (or "!" when something needs a look).
        public static void Draw(Graphics g, RectangleF box, float progress, Color main, Color tick, bool warning)
        {
            float ms = progress * 1400f;
            float outline = Ease(Clamp(ms / 900f)), fill = Clamp((ms - 750f) / 400f), check = Ease(Clamp((ms - 1050f) / 350f));
            g.SmoothingMode = SmoothingMode.AntiAlias;
            var state = g.Save();
            float s = Math.Min(box.Width, box.Height) / 58f;
            g.TranslateTransform(box.X + (box.Width - 56 * s) / 2 - 26 * s, box.Y + (box.Height - 56 * s) / 2 - 26.5f * s);
            g.ScaleTransform(s, s);
            if (fill > 0)
            {
                using (var path = new GraphicsPath())
                {
                    path.AddPolygon(Outline);
                    using (var b = new SolidBrush(Color.FromArgb((int)(fill * 255), main))) g.FillPath(b, path);
                }
            }
            if (fill < 1)
            {
                var pts = Trim(Outline, outline);
                if (pts.Length > 1)
                    using (var pen = new Pen(main, 2.6f) { LineJoin = LineJoin.Round, StartCap = LineCap.Round, EndCap = LineCap.Round })
                        g.DrawLines(pen, pts);
            }
            if (check > 0)
            {
                var pts = warning ? new[] { new PointF(54, 41), new PointF(54, 41 + 15 * check) } : Trim(Check, check);
                if (pts.Length > 1)
                    using (var pen = new Pen(tick, 5.6f) { LineJoin = LineJoin.Round, StartCap = LineCap.Round, EndCap = LineCap.Round })
                        g.DrawLines(pen, pts);
                if (warning) using (var dot = new SolidBrush(tick)) g.FillEllipse(dot, 54 - 3.2f, 66 - 3.2f, 6.4f, 6.4f);
            }
            g.Restore(state);
        }

        public static Bitmap Bitmap(int size, float progress, bool warning)
        {
            var b = new Bitmap(size, size);
            using (var g = Graphics.FromImage(b)) { g.Clear(Color.Transparent); Draw(g, new RectangleF(0, 0, size, size), progress, warning); }
            return b;
        }

        public static Icon Icon(bool warning, bool unknown)
        {
            using (var b = Bitmap(64, 1f, warning))
            using (var o = new Bitmap(64, 64))
            {
                using (var g = Graphics.FromImage(o))
                using (var a = new System.Drawing.Imaging.ImageAttributes())
                {
                    // Not reporting: the logo in grey, half transparent.
                    float k = unknown ? 1f / 3 : 0;
                    var m = unknown
                        ? new System.Drawing.Imaging.ColorMatrix(new[] { new[] { k, k, k, 0, 0 }, new[] { k, k, k, 0, 0 }, new[] { k, k, k, 0, 0 }, new[] { 0, 0, 0, 0.55f, 0 }, new[] { 0, 0, 0, 0, 1f } })
                        : new System.Drawing.Imaging.ColorMatrix();
                    a.SetColorMatrix(m);
                    g.DrawImage(b, new Rectangle(0, 0, 64, 64), 0, 0, 64, 64, GraphicsUnit.Pixel, a);
                }
                IntPtr h = o.GetHicon();
                return (Icon)System.Drawing.Icon.FromHandle(h).Clone();
            }
        }
    }

    // A control that shows the logo, and draws it when Play() is called.
    class LogoView : Control
    {
        readonly System.Windows.Forms.Timer timer = new System.Windows.Forms.Timer { Interval = 15 };
        readonly Stopwatch clock = new Stopwatch();
        float progress = 1f;
        public bool Warning;
        // Set: the shield and its tick in these colours (on the protection tile).
        public Color Shield = Color.Empty, Tick = Color.Empty;

        public LogoView()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.SupportsTransparentBackColor, true);
            BackColor = Color.Transparent;
            timer.Tick += delegate
            {
                progress = Math.Min(1f, clock.ElapsedMilliseconds / 1400f);
                if (progress >= 1f) timer.Stop();
                Invalidate();
            };
        }

        public void Play() { progress = 0; clock.Restart(); timer.Start(); Invalidate(); }

        protected override void OnPaint(PaintEventArgs e) 
        {
            var box = new RectangleF(0, 0, Width, Height);
            if (Shield.IsEmpty) Logo.Draw(e.Graphics, box, progress, Warning); else Logo.Draw(e.Graphics, box, progress, Shield, Tick, Warning);
        }

        protected override void Dispose(bool disposing) { if (disposing) timer.Dispose(); base.Dispose(disposing); }
    }

    // ── Colours of Thurea's windows: Settings → Appearance, shared with the Thurea window, the
    //    extension and Android (prefs "theme" and "accent"; the palettes are control.html's) ──

    static class Theme
    {
        public static Color Bg, Card, Line, Text, Muted, Accent, AccentSoft, AccentInk, Good, Warn, Safe, OnSafe, WarnSoft;
        public static bool Dark, Expressive;

        // Settings → Appearance: value, name, what it looks like.
        public static readonly string[][] Themes =
        {
            new[] { "auto", "System", "Follows Windows' light or dark mode" },
            new[] { "light", "Light", "Bright and clean" },
            new[] { "dark", "Dark", "Easy on the eyes" },
            new[] { "black", "Black", "True black for OLED" },
            new[] { "expressive", "Material You Expressive", "Bold colour, rounder shapes" },
        };
        // Material You Expressive's accent, as an OKLCH hue (as control.html and Android).
        public static readonly string[] Accents = { "blue", "green", "purple", "rose", "amber" };
        static readonly int[] Hues = { 255, 150, 300, 5, 70 };

        static Theme() { Load(); }

        public static string Current() { return Prefs.Choice("theme", Themes.Select(t => t[0]).ToArray()); }
        public static string CurrentAccent() { return Prefs.Choice("accent", Accents); }

        /// Windows' "Choose your app mode": light unless it says dark.
        public static bool SystemDark()
        {
            try
            {
                var v = Microsoft.Win32.Registry.GetValue(@"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize", "AppsUseLightTheme", 1);
                return v is int && (int)v == 0;
            }
            catch (Exception) { return false; }
        }

        /// Reads the chosen theme. Windows made after this use its colours.
        public static void Load()
        {
            string theme = Current();
            Expressive = theme == "expressive";
            bool dark = theme == "dark" || theme == "black" || ((theme == "auto" || Expressive) && SystemDark());
            Dark = dark;
            // The protection tile: green when all is well, amber when something needs a look (control.html).
            Safe = Rgb(dark ? 0x125C49 : 0x0E6B54); OnSafe = Rgb(dark ? 0xEFFCF6 : 0xFFFFFF); WarnSoft = Rgb(dark ? 0x40300F : 0xFFEBC2);
            if (Expressive) { Tonal(Hues[Array.IndexOf(Accents, CurrentAccent())], dark); return; }
            if (theme == "black")
                Set(0x000000, 0x110E19, 0x2B243D, 0xF3EFFC, 0xB9AECD, 0xB9A6FF, 0x2A2246, 0x1F1247, 0x7FDDB9, 0xFFC868);
            else if (dark)
                Set(0x16121F, 0x221C30, 0x3D3450, 0xF3EFFC, 0xB9AECD, 0xB9A6FF, 0x382E5C, 0x1F1247, 0x7FDDB9, 0xFFC868);
            else
                Set(0xF4F1FB, 0xFFFFFF, 0xDFD8F0, 0x241B3A, 0x5F5578, 0x5B3FD6, 0xE9E3FB, 0xFFFFFF, 0x0E6B54, 0x8A5200);
        }

        static void Set(int bg, int card, int line, int text, int muted, int accent, int soft, int ink, int good, int warn)
        {
            Bg = Rgb(bg); Card = Rgb(card); Line = Rgb(line); Text = Rgb(text); Muted = Rgb(muted);
            Accent = Rgb(accent); AccentSoft = Rgb(soft); AccentInk = Rgb(ink); Good = Rgb(good); Warn = Rgb(warn);
        }

        static Color Rgb(int x) { return Color.FromArgb((x >> 16) & 0xFF, (x >> 8) & 0xFF, x & 0xFF); }

        // control.html's tonal(): every tone from one hue, at the lightness its role needs.
        static void Tonal(int h, bool dark)
        {
            if (dark)
            {
                Bg = Oklch(14, .012, h); Card = Oklch(19, .018, h); Line = Oklch(31, .03, h); Text = Oklch(94, .01, h); Muted = Oklch(78, .03, h);
                Accent = Oklch(82, .13, h); AccentSoft = Oklch(32, .07, h); AccentInk = Oklch(22, .06, h); Good = Oklch(80, .15, 150); Warn = Oklch(84, .14, 80);
            }
            else
            {
                Bg = Oklch(97.5, .008, h); Card = Oklch(99.5, .004, h); Line = Oklch(88, .025, h); Text = Oklch(20, .02, h); Muted = Oklch(42, .03, h);
                Accent = Oklch(48, .17, h); AccentSoft = Oklch(91, .05, h); AccentInk = Color.White; Good = Oklch(50, .13, 150); Warn = Oklch(55, .13, 70);
            }
        }

        /// CSS oklch(L% C H) in sRGB (clipped to the gamut, as browsers show it).
        public static Color Oklch(double l, double c, double h)
        {
            double L = l / 100, a = c * Math.Cos(h * Math.PI / 180), b = c * Math.Sin(h * Math.PI / 180);
            double l_ = L + 0.3963377774 * a + 0.2158037573 * b, m_ = L - 0.1055613458 * a - 0.0638541728 * b, s_ = L - 0.0894841775 * a - 1.2914855480 * b;
            double lc = l_ * l_ * l_, mc = m_ * m_ * m_, sc = s_ * s_ * s_;
            double r = 4.0767416621 * lc - 3.3077115913 * mc + 0.2309699292 * sc;
            double g = -1.2684380046 * lc + 2.6097574011 * mc - 0.3413193965 * sc;
            double bl = -0.0041960863 * lc - 0.7034186147 * mc + 1.7076147010 * sc;
            return Color.FromArgb(Channel(r), Channel(g), Channel(bl));
        }

        static int Channel(double x)
        {
            x = Math.Max(0, Math.Min(1, x));
            x = x <= 0.0031308 ? 12.92 * x : 1.055 * Math.Pow(x, 1 / 2.4) - 0.055;
            return (int)Math.Round(x * 255);
        }

        /// Headings: bigger and bolder in Material You Expressive (design/tokens.json).
        public static float Heading(float size) { return Expressive ? size * 1.2f : size; }

        public static Label Label(string text, float size, Color color, FontStyle style = FontStyle.Regular)
        {
            return new Label { Text = text, AutoSize = false, ForeColor = color, BackColor = Color.Transparent, Font = new Font("Segoe UI", size, style), UseMnemonic = false };
        }

        public static Button Button(string text, bool primary)
        {
            return new PillButton { Text = text, Font = new Font("Segoe UI Semibold", 10.5f), Cursor = Cursors.Hand, Height = Expressive ? 48 : 46,
                BackColor = primary ? Accent : AccentSoft, ForeColor = primary ? AccentInk : Text };
        }

        public static CheckBox Check(string text, bool on)
        {
            return new Switch { Text = text, Checked = on, ForeColor = Text, BackColor = Color.Transparent, Font = new Font("Segoe UI Semibold", 11f), Cursor = Cursors.Hand };
        }

        /// The colour behind a control: its parent's, past the transparent ones.
        public static Color Behind(Control c)
        {
            for (var p = c.Parent; p != null; p = p.Parent)
            {
                var t = p as Tile;
                if (t != null) return t.Fill;
                if (p.BackColor.A == 255) return p.BackColor;
            }
            return Bg;
        }

        public static GraphicsPath Round(float x, float y, float w, float h, float r)
        {
            var p = new GraphicsPath();
            float d = Math.Max(1, Math.Min(r * 2, Math.Min(w, h)));
            p.AddArc(x, y, d, d, 180, 90);
            p.AddArc(x + w - d, y, d, d, 270, 90);
            p.AddArc(x + w - d, y + h - d, d, d, 0, 90);
            p.AddArc(x, y + h - d, d, d, 90, 90);
            p.CloseFigure();
            return p;
        }

        public static ComboBox Choice(string name, IEnumerable<string> items, int selected)
        {
            var c = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, FlatStyle = FlatStyle.Flat, BackColor = Card, ForeColor = Text, Font = new Font("Segoe UI", 10f), Cursor = Cursors.Hand, AccessibleName = name };
            c.Items.AddRange(items.Cast<object>().ToArray());
            c.SelectedIndex = Math.Max(0, selected);
            return c;
        }
    }

    // A rounded card, in its own colour.
    class Tile : Panel
    {
        Color fill = Theme.Card;
        public Color Fill { get { return fill; } set { fill = value; Invalidate(true); } }

        public Tile()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
        }

        protected override void OnPaintBackground(PaintEventArgs e)
        {
            var g = e.Graphics;
            g.Clear(Theme.Behind(this));
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.PixelOffsetMode = PixelOffsetMode.Half;
            using (var box = Theme.Round(0, 0, Width, Height, Theme.Expressive ? 32 : 24))
            using (var b = new SolidBrush(fill)) g.FillPath(b, box);
        }
    }

    // A pill: filled for the main action, soft for the others. BackColor is its colour.
    class PillButton : Button
    {
        bool over, down;

        public PillButton()
        {
            FlatStyle = FlatStyle.Flat;
            FlatAppearance.BorderSize = 0;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
        }

        protected override void OnMouseEnter(EventArgs e) { over = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { over = down = false; Invalidate(); base.OnMouseLeave(e); }
        protected override void OnMouseDown(MouseEventArgs e) { down = true; Invalidate(); base.OnMouseDown(e); }
        protected override void OnMouseUp(MouseEventArgs e) { down = false; Invalidate(); base.OnMouseUp(e); }

        protected override void OnPaint(PaintEventArgs e)
        {
            // High contrast: Windows' own colours, and an outline instead of a fill.
            bool plain = SystemInformation.HighContrast;
            var g = e.Graphics;
            g.Clear(plain ? SystemColors.Control : Theme.Behind(this));
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.PixelOffsetMode = PixelOffsetMode.Half;
            using (var box = Theme.Round(1, 1, Width - 2, Height - 2, Height))
            {
                using (var b = new SolidBrush(plain ? SystemColors.Control : BackColor)) g.FillPath(b, box);
                if (!plain && (over || down)) using (var b = new SolidBrush(Color.FromArgb(down ? 44 : 22, ForeColor))) g.FillPath(b, box);
                if (plain) using (var p = new Pen(SystemColors.ControlText, 1)) g.DrawPath(p, box);
            }
            if (Focused && ShowFocusCues)
                using (var ring = Theme.Round(4, 4, Width - 8, Height - 8, Height))
                using (var p = new Pen(plain ? SystemColors.Highlight : ForeColor, 2)) g.DrawPath(p, ring);
            var ink = plain ? SystemColors.ControlText : ForeColor;
            TextRenderer.DrawText(g, Text, Font, ClientRectangle, Enabled ? ink : Color.FromArgb(150, ink),
                TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine | TextFormatFlags.NoPrefix);
        }
    }

    // A check box drawn as the switch of Thurea's other apps: the label on the left, the switch on the right.
    class Switch : CheckBox
    {
        public Switch()
        {
            AutoSize = false;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            bool plain = SystemInformation.HighContrast;
            var g = e.Graphics;
            g.Clear(plain ? SystemColors.Control : Theme.Behind(this));
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.PixelOffsetMode = PixelOffsetMode.Half;
            float w = 46, h = 28, x = Width - w - 2, y = (Height - h) / 2f;
            var on = plain ? SystemColors.Highlight : Theme.Accent;
            var off = plain ? SystemColors.GrayText : Color.FromArgb((Theme.Muted.R + Theme.Card.R) / 2, (Theme.Muted.G + Theme.Card.G) / 2, (Theme.Muted.B + Theme.Card.B) / 2);
            using (var track = Theme.Round(x, y, w, h, h)) using (var b = new SolidBrush(Checked ? on : off)) g.FillPath(b, track);
            using (var b = new SolidBrush(plain ? SystemColors.Window : Checked ? Theme.AccentInk : Color.White)) g.FillEllipse(b, Checked ? x + w - h + 4 : x + 4, y + 4, h - 8, h - 8);
            TextRenderer.DrawText(g, Text, Font, new Rectangle(2, 0, (int)x - 10, Height), plain ? SystemColors.ControlText : ForeColor,
                TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.NoPrefix | TextFormatFlags.WordBreak | TextFormatFlags.NoPadding);
            if (Focused && ShowFocusCues)
                using (var ring = Theme.Round(x - 2, y - 2, w + 4, h + 4, h)) using (var p = new Pen(plain ? SystemColors.ControlText : Theme.Text, 2)) g.DrawPath(p, ring);
        }
    }

    class ThureaForm : Form
    {
        enum WindowAttribute
        {
            UseImmersiveDarkMode = 20,
            CornerPreference = 33,
            BorderColor = 34,
            CaptionColor = 35,
            TextColor = 36
        }

        const int RoundCorners = 2;
        const int NoBorderColor = unchecked((int)0xFFFFFFFE);

        [DllImport("dwmapi.dll", ExactSpelling = true)]
        static extern int DwmSetWindowAttribute(IntPtr window, WindowAttribute attribute, ref int value, int size);

        protected ThureaForm()
        {
            BackColor = Theme.Bg;
            ForeColor = Theme.Text;
            Font = new Font("Segoe UI", 10f);
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            using (var b = Logo.Bitmap(64, 1f, false)) Icon = System.Drawing.Icon.FromHandle(b.GetHicon());
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            if (SystemInformation.HighContrast) return;

            // Keep the native caption and window controls. Older Windows versions ignore any
            // attributes they do not support.
            SetWindowAttribute(WindowAttribute.UseImmersiveDarkMode, Theme.Dark ? 1 : 0);
            SetWindowAttribute(WindowAttribute.CornerPreference, RoundCorners);
            SetWindowAttribute(WindowAttribute.BorderColor, NoBorderColor);
            SetWindowAttribute(WindowAttribute.CaptionColor, ColorTranslator.ToWin32(BackColor));
            SetWindowAttribute(WindowAttribute.TextColor, ColorTranslator.ToWin32(ForeColor));
        }

        void SetWindowAttribute(WindowAttribute attribute, int value)
        {
            DwmSetWindowAttribute(Handle, attribute, ref value, sizeof(int));
        }
    }

    // ── Tray icon ──

    class TrayContext : ApplicationContext
    {
        // Another ThureaTray.exe started by the user: open the window of the running one.
        static readonly string SignalName = "Local\\ThureaTrayOpen", KeepSignalName = "Local\\ThureaTrayKeepPhone";
        public static void Signal(bool keepPhone)
        {
            try { EventWaitHandle e; if (EventWaitHandle.TryOpenExisting(keepPhone ? KeepSignalName : SignalName, out e)) e.Set(); } catch (Exception) { }
        }

        readonly NotifyIcon icon = new NotifyIcon();
        readonly ToolStripMenuItem header = new ToolStripMenuItem("Thurea") { Enabled = false };
        readonly ToolStripMenuItem verseItem = new ToolStripMenuItem("") { Enabled = false };
        readonly System.Windows.Forms.Timer timer = new System.Windows.Forms.Timer();
        readonly EventWaitHandle openSignal = new EventWaitHandle(false, EventResetMode.AutoReset, SignalName);
        readonly EventWaitHandle keepSignal = new EventWaitHandle(false, EventResetMode.AutoReset, KeepSignalName);
        // Created on the UI thread with its window handle made at once, so the signal thread can
        // hand work to the UI thread (a SynchronizationContext made before the message loop
        // would run it on the calling thread, with no message loop, and the window would hang).
        readonly Control ui = new Control();
        bool? lastOk;
        MainForm main;
        PhoneForm phone;
        ShareForm share;

        public TrayContext(bool openWindow)
        {
            ui.CreateControl();
            IntPtr forceHandle = ui.Handle;
            var menu = new ContextMenuStrip();
            menu.Items.Add(header);
            menu.Items.Add(verseItem);
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add("Open Thurea", null, delegate { ShowMain(); });
            menu.Items.Add("Family...", null, delegate { OpenFamily(); });
            menu.Items.Add("Set up a phone...", null, delegate { ShowPhone(); });
            menu.Items.Add("Get Thurea on another device...", null, delegate { ShowShare(); });
            menu.Items.Add("Re-apply protection now", null, delegate { Reapply(); });
            menu.Items.Add("Check for updates now", null, delegate { CheckForUpdate(); });
            menu.Opening += delegate { Refresh(); };
            icon.ContextMenuStrip = menu;
            icon.Icon = Logo.Icon(false, true);
            icon.Text = "Thurea";
            icon.Visible = true;
            icon.MouseClick += (s, e) => { if (e.Button == MouseButtons.Left) ShowMain(); };
            timer.Interval = 30000;
            timer.Tick += delegate { Refresh(); };
            timer.Start();
            new Thread(() => { while (true) { openSignal.WaitOne(); try { ui.BeginInvoke((MethodInvoker)ShowMain); } catch (Exception) { } } }) { IsBackground = true }.Start();
            new Thread(() => { while (true) { keepSignal.WaitOne(); try { ui.BeginInvoke((MethodInvoker)delegate { ShowPhone(true); }); } catch (Exception) { } } }) { IsBackground = true }.Start();
            // System and Expressive follow Windows' light or dark mode, as it changes.
            Microsoft.Win32.SystemEvents.UserPreferenceChanged += OnSystemTheme;
            Refresh();
            if (openWindow) ShowMain();
        }

        void OnSystemTheme(object sender, Microsoft.Win32.UserPreferenceChangedEventArgs e)
        {
            if (e.Category != Microsoft.Win32.UserPreferenceCategory.General) return;
            bool was = Theme.Dark;
            Theme.Load();
            if (Theme.Dark != was) try { ui.BeginInvoke((MethodInvoker)delegate { Restyle(false); }); } catch (Exception) { }
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing) Microsoft.Win32.SystemEvents.UserPreferenceChanged -= OnSystemTheme;
            base.Dispose(disposing);
        }

        /// The theme changed (Settings → Appearance): remake the Thurea window in it, where it was,
        /// on Settings. The phone and share windows take it the next time they open.
        public void Restyle() { Restyle(true); }

        void Restyle(bool onSettings)
        {
            Theme.Load();
            if (main == null || main.IsDisposed) return;
            var old = main;
            bool settingsOpen = onSettings || old.OnSettings;
            main = new MainForm(this, settingsOpen) { StartPosition = FormStartPosition.Manual, Location = old.Location };
            main.Render(Status.Read());
            main.Show();
            old.Close();
            main.Activate();
        }

        /// Settings → Updates → Check now: runs the "Thurea Update" task (as Administrator; it also
        /// runs by itself every 15 minutes). False if it couldn't start (the user said no).
        public bool CheckForUpdate()
        {
            try
            {
                var p = new ProcessStartInfo("schtasks.exe", "/run /tn \"\\Thurea\\Thurea Update\"") { Verb = "runas", UseShellExecute = true, WindowStyle = ProcessWindowStyle.Hidden };
                Process.Start(p).WaitForExit();
                icon.ShowBalloonTip(5000, "Thurea", "Checking GitHub for a newer Thurea...", ToolTipIcon.Info);
                return true;
            }
            catch (Exception) { return false; }
        }

        void Refresh()
        {
            var s = Status.Read();
            string text = "Thurea: " + s.Line;
            header.Text = text;
            icon.Text = text.Length > 63 ? text.Substring(0, 63) : text;
            var old = icon.Icon;
            icon.Icon = Logo.Icon(!s.Ok && s.Known, !s.Known);
            if (old != null) old.Dispose();
            var v = Prefs.Get("verses") ? Verses.Today() : null;
            verseItem.Visible = v != null;
            if (v != null) { verseItem.Text = v[0] + " (" + v[2] + ")"; verseItem.ToolTipText = v[1]; }
            if (lastOk == true && !s.Ok) icon.ShowBalloonTip(10000, "Thurea", s.Line + ". Thurea puts it back within 5 minutes.", ToolTipIcon.Warning);
            lastOk = s.Ok;
            if (main != null && !main.IsDisposed) main.Render(s);
        }

        void ShowMain()
        {
            if (main == null || main.IsDisposed)
            {
                main = new MainForm(this);
                main.Show();
            }
            else { if (main.WindowState == FormWindowState.Minimized) main.WindowState = FormWindowState.Normal; main.Activate(); }
            main.Render(Status.Read());
        }

        /// The parents' control center (a page served by thurea.exe on this PC only, opened in the browser).
        /// `thurea control-center` returns within seconds (the page's server keeps running on its
        /// own): if it failed, say why; if no browser window could be opened, it printed the address.
        public void OpenFamily()
        {
            Process p;
            var output = new StringBuilder();
            try
            {
                p = new Process { StartInfo = new ProcessStartInfo(Path.Combine(Paths.Home, "thurea.exe"), "control-center")
                    { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true } };
                // Events, not ReadToEnd: the server it starts may hold the pipes open for a while.
                DataReceivedEventHandler collect = (s, e) => { if (e.Data != null) lock (output) output.AppendLine(e.Data); };
                p.OutputDataReceived += collect;
                p.ErrorDataReceived += collect;
                p.Start();
                p.BeginOutputReadLine();
                p.BeginErrorReadLine();
            }
            catch (Exception e) { MessageBox.Show("Couldn't open the family control center: " + e.Message, "Thurea"); return; }
            new Thread(() =>
            {
                try
                {
                    if (!p.WaitForExit(30000)) return;
                    Thread.Sleep(300);
                    string text; lock (output) text = output.ToString().Trim();
                    int code = p.ExitCode;
                    ui.BeginInvoke((MethodInvoker)delegate
                    {
                        if (code != 0)
                        {
                            MessageBox.Show("Couldn't open the family control center:\n\n" + text.Replace("thurea: ", ""), "Thurea", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                            return;
                        }
                        int at = text.IndexOf("http://127.0.0.1:");
                        if (at < 0) return;
                        string url = text.Substring(at).Split(new[] { ' ', '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries)[0];
                        try { Process.Start(new ProcessStartInfo(url) { UseShellExecute = true }); }
                        catch (Exception) { MessageBox.Show("Open this address in a browser on this PC:\n\n" + url, "Thurea family"); }
                    });
                }
                catch (Exception) { }
            }) { IsBackground = true }.Start();
        }

        // "Keep my phone" (set up a phone in use, without a reset) is the first choice.
        public void ShowPhone() { ShowPhone(true); }

        public void ShowPhone(bool keep)
        {
            if (phone != null && !phone.IsDisposed) { if (keep) phone.SetMode(true); phone.Activate(); return; }
            phone = new PhoneForm();
            phone.SetMode(keep);
            phone.Show();
        }

        public void ShowShare()
        {
            if (share != null && !share.IsDisposed) { share.Activate(); return; }
            share = new ShareForm();
            share.Show();
        }

        public void Reapply()
        {
            try
            {
                var p = new ProcessStartInfo("schtasks.exe", "/run /tn \"\\Thurea\\Thurea\"") { Verb = "runas", UseShellExecute = true, WindowStyle = ProcessWindowStyle.Hidden };
                Process.Start(p).WaitForExit();
                icon.ShowBalloonTip(5000, "Thurea", "Re-applying protection...", ToolTipIcon.Info);
                var t = new System.Windows.Forms.Timer { Interval = 20000 };
                t.Tick += delegate { t.Stop(); t.Dispose(); Refresh(); };
                t.Start();
            }
            catch (Exception) { }   // the user said no to Administrator: the task runs by itself every 5 minutes
        }
    }

    // ── The Thurea window ──

    class MainForm : ThureaForm
    {
        readonly TrayContext tray;
        readonly LogoView logo = new LogoView();
        readonly Label line = Theme.Label("", 10.5f, Theme.Muted);
        readonly Label version = Theme.Label("", 9f, Theme.Muted);
        readonly Tile head = new Tile();
        readonly Label headline = Theme.Label("", Theme.Heading(21f), Theme.Text, FontStyle.Bold);
        readonly Tile verseCard = new Tile();
        readonly Label verseText = Theme.Label("", 12.5f, Theme.Text);
        readonly Label verseRef = Theme.Label("", 9.5f, Theme.Muted);
        readonly Label about = Theme.Label("", 10f, Theme.Text);
        readonly Label updateTitle = Theme.Label("", 10.5f, Theme.Text, FontStyle.Bold);
        readonly Label updateNote = Theme.Label("", 9f, Theme.Muted);
        readonly Button updateBtn = Theme.Button("Check now", false);
        readonly System.Windows.Forms.Timer updateTimer = new System.Windows.Forms.Timer { Interval = 10000 };
        int updateRereads;
        readonly FlowLayoutPanel home = CreatePage();
        readonly FlowLayoutPanel settings = CreatePage();
        readonly ToolTip hints = new ToolTip();
        readonly Button gear, back;
        const int W = 472;

        public MainForm(TrayContext tray) : this(tray, false) { }

        // onSettings: open on Settings, without the opening animation (the window was remade
        // because the theme changed).
        public MainForm(TrayContext tray, bool onSettings)
        {
            this.tray = tray;
            Text = "Thurea";
            ClientSize = new Size(W + 48, 300);
            settings.Visible = false;
            Controls.AddRange(new Control[] { home, settings });

            var bar = new Panel { Width = W, Height = 54, Margin = Padding.Empty };
            var title = Theme.Label("Thurea", Theme.Heading(22f), Theme.Text, FontStyle.Bold);
            title.Bounds = new Rectangle(2, 0, W - 130, 54);
            bar.Controls.Add(title);
            gear = NavigationButton("Settings", "Settings", W - 104, 104);
            gear.Click += delegate { ShowSettings(true); };
            bar.Controls.Add(gear);
            home.Controls.Add(bar);

            // Is this computer protected? One tile; its shield draws itself as the window opens.
            head.Size = new Size(W, 152);
            head.Margin = new Padding(0, 4, 0, 0);
            logo.Bounds = new Rectangle(18, 28, 96, 96);
            head.Controls.Add(logo);
            headline.Bounds = new Rectangle(126, 14, W - 142, 50);
            head.Controls.Add(headline);
            line.Font = new Font("Segoe UI", 11f);
            line.Bounds = new Rectangle(128, 62, W - 144, 46);
            head.Controls.Add(line);
            version.Font = new Font("Segoe UI", 9.5f);
            version.Bounds = new Rectangle(128, 110, W - 144, 22);
            head.Controls.Add(version);
            home.Controls.Add(head);

            // Verse of the day.
            verseCard.Width = W;
            verseCard.Margin = new Padding(0, 12, 0, 0);
            verseText.Location = new Point(22, 18);
            verseCard.Controls.Add(verseText);
            verseCard.Controls.Add(verseRef);
            home.Controls.Add(verseCard);

            // Parents' control center first: children's requests, rules, devices (thurea.exe control-center).
            var familyBtn = Theme.Button("Open Family", true); familyBtn.Size = new Size(W, 50); familyBtn.Margin = new Padding(0, 16, 0, 0);
            familyBtn.Click += delegate { tray.OpenFamily(); };
            home.Controls.Add(familyBtn);
            var actions = new Panel { Width = W, Height = 60, Margin = Padding.Empty };
            var phoneBtn = Theme.Button("Set up a phone", false); phoneBtn.Bounds = new Rectangle(0, 10, (W - 10) / 2, 48); phoneBtn.Click += delegate { tray.ShowPhone(); };
            var shareBtn = Theme.Button("Another device", false); shareBtn.Bounds = new Rectangle((W + 10) / 2, 10, (W - 10) / 2, 48); shareBtn.Click += delegate { tray.ShowShare(); };
            actions.Controls.AddRange(new Control[] { phoneBtn, shareBtn });
            home.Controls.Add(actions);

            var settingsHeader = new Panel { Width = W, Height = 54, Margin = Padding.Empty };
            back = NavigationButton("Back", "Back to Thurea", 0, 78);
            back.Click += delegate { ShowSettings(false); };
            settingsHeader.Controls.Add(back);
            var settingsTitle = Theme.Label("Settings", Theme.Heading(20f), Theme.Text, FontStyle.Bold);
            settingsTitle.Bounds = new Rectangle(90, 0, W - 90, 52);
            settingsHeader.Controls.Add(settingsTitle);
            settings.Controls.Add(settingsHeader);
            AddSetting("verses", "Verse of the day", "A Bible verse here each day (NIV)");
            AddSetting("animation", "Opening animation", "The Thurea logo draws itself when Thurea opens");

            // Appearance: one drop-down for the theme (and Expressive's colour beside it), with a
            // small preview, as in the Thurea window and on Android. Shared with them: prefs.json.
            AddHeading("Appearance");
            AddAppearance();

            // Updates: as on Android and in the Thurea window. The "Thurea Update" task checks
            // GitHub every 15 minutes (and at once when another device has a newer Thurea).
            AddHeading("Updates");
            updateTitle.Size = new Size(W, 22);
            updateTitle.Margin = new Padding(0, 8, 0, 0);
            settings.Controls.Add(updateTitle);
            updateNote.Size = new Size(W, 36);
            updateNote.Margin = new Padding(0, 0, 0, 2);
            settings.Controls.Add(updateNote);
            updateBtn.Width = 130;
            updateBtn.Margin = new Padding(0, 2, 0, 2);
            updateBtn.Click += delegate { CheckForUpdate(); };
            settings.Controls.Add(updateBtn);
            var updateHelp = Theme.Label("Needs Administrator, like re-applying protection.", 9f, Theme.Muted);
            updateHelp.Size = new Size(W, 22);
            updateHelp.Margin = new Padding(0, 0, 0, 4);
            settings.Controls.Add(updateHelp);
            updateTimer.Tick += delegate { RenderUpdate(); if (--updateRereads <= 0) updateTimer.Stop(); };

            // Protection: re-apply now instead of waiting for the 5-minute check.
            AddHeading("Protection");
            var applyBtn = Theme.Button("Re-apply protection now", true);
            applyBtn.Width = 240;
            applyBtn.Margin = new Padding(0, 8, 0, 2);
            applyBtn.Click += delegate { tray.Reapply(); };
            settings.Controls.Add(applyBtn);
            var applyHelp = Theme.Label("Thurea also checks and re-applies by itself every 5 minutes. Needs Administrator.", 9f, Theme.Muted);
            applyHelp.Size = new Size(W, 22);
            applyHelp.Margin = new Padding(0, 0, 0, 4);
            settings.Controls.Add(applyHelp);

            // About: version, copyright and licence.
            AddHeading("About");
            about.Size = new Size(W, 22);
            about.Margin = new Padding(0, 6, 0, 0);
            settings.Controls.Add(about);
            var copyright = new LinkLabel
            {
                Text = "\u00a9 2026 Luke Shaddick (ShaddickDev). Free and open source under the MIT License. Licence",
                AutoSize = false, Width = W, Height = 40, ForeColor = Theme.Muted, LinkColor = Theme.Accent, ActiveLinkColor = Theme.Accent,
                BackColor = Color.Transparent, Font = new Font("Segoe UI", 9f), Margin = new Padding(0, 4, 0, 0)
            };
            copyright.LinkArea = new LinkArea(copyright.Text.Length - "Licence".Length, "Licence".Length);
            copyright.LinkClicked += delegate { try { Process.Start("notepad.exe", "\"" + Paths.License + "\""); } catch (Exception) { } };
            settings.Controls.Add(copyright);
            var source = new LinkLabel
            {
                Text = "github.com/ShaddickDev/thurea", AutoSize = true, LinkColor = Theme.Accent, ActiveLinkColor = Theme.Accent,
                BackColor = Color.Transparent, Font = new Font("Segoe UI", 9f), Margin = new Padding(0, 2, 0, 0)
            };
            source.LinkClicked += delegate { try { Process.Start(new ProcessStartInfo("https://github.com/ShaddickDev/thurea") { UseShellExecute = true }); } catch (Exception) { } };
            settings.Controls.Add(source);

            var credits = new LinkLabel
            {
                Text = "Verses: New International Version® NIV®, copyright © 1973, 1978, 1984, 2011 by Biblica, Inc.™ Used by permission. All rights reserved worldwide. Adult-site list: StevenBlack/hosts (MIT) and The Block List Project (Unlicense). "
                     + "Filters: EasyList / EasyPrivacy (GPL-3.0 or CC BY-SA 3.0). All credits",
                AutoSize = false, Width = W, Height = 84, ForeColor = Theme.Muted, LinkColor = Theme.Accent, ActiveLinkColor = Theme.Accent,
                BackColor = Color.Transparent, Font = new Font("Segoe UI", 8.5f), Margin = new Padding(0, 12, 0, 0)
            };
            credits.LinkArea = new LinkArea(credits.Text.Length - "All credits".Length, "All credits".Length);
            credits.LinkClicked += delegate { try { Process.Start("notepad.exe", "\"" + Paths.Credits + "\""); } catch (Exception) { } };
            settings.Controls.Add(credits);

            if (onSettings) { home.Visible = false; settings.Visible = true; Shown += delegate { FitPage(settings); }; }
            else Shown += delegate { if (Prefs.Get("animation")) logo.Play(); };
        }

        void AddAppearance()
        {
            string current = Theme.Current();
            int at = Array.FindIndex(Theme.Themes, t => t[0] == current);
            var row = new Panel { Width = W, Height = 64, Margin = new Padding(0, 8, 0, 4) };
            var preview = new ThemePreview { Bounds = new Rectangle(0, 4, 40, 40) };
            row.Controls.Add(preview);
            var name = Theme.Label("Theme", 10.5f, Theme.Text, FontStyle.Bold);
            name.Bounds = new Rectangle(52, 2, W - 190 - 64, 22);
            row.Controls.Add(name);
            var what = Theme.Label(Theme.Themes[Math.Max(0, at)][2], 9f, Theme.Muted);
            what.Bounds = new Rectangle(52, 24, W - 190 - 64, 36);
            row.Controls.Add(what);
            bool expressive = current == "expressive";
            var theme = Theme.Choice("Theme", Theme.Themes.Select(t => t[1]), at);
            theme.Bounds = new Rectangle(W - 190, 6, 190, 28);
            hints.SetToolTip(theme, "Theme");
            theme.SelectionChangeCommitted += delegate { Choose("theme", Theme.Themes[theme.SelectedIndex][0]); };
            row.Controls.Add(theme);
            if (expressive)
            {
                // Expressive's colour: the accent its tonal palette grows from.
                string accent = Theme.CurrentAccent();
                var colour = Theme.Choice("Colour", Theme.Accents.Select(a => char.ToUpperInvariant(a[0]) + a.Substring(1)), Array.IndexOf(Theme.Accents, accent));
                colour.Bounds = new Rectangle(W - 190, 40, 190, 28);
                hints.SetToolTip(colour, "Colour");
                colour.SelectionChangeCommitted += delegate { Choose("accent", Theme.Accents[colour.SelectedIndex]); };
                row.Controls.Add(colour);
                row.Height = 76;
            }
            settings.Controls.Add(row);
        }

        // A new theme: save it (the Thurea window and the extension read the same file) and remake
        // this window in it, still on Settings. After this event: the drop-down is still in use.
        void Choose(string key, string value)
        {
            Prefs.Set(key, value);
            BeginInvoke((MethodInvoker)delegate { tray.Restyle(); });
        }

        // The last check, as Thurea.ps1 -Update saved it (C:\ProgramData\Thurea\update.json).
        void RenderUpdate()
        {
            var u = UpdateState.Read();
            string have = Status.Read().Version;
            updateTitle.Text = have != "" ? "Thurea " + have : "Thurea";
            updateNote.Text = u.Checked == DateTime.MinValue
                ? "Checks GitHub every 15 minutes, and at once when another of your devices has a newer Thurea"
                : u.Note + " (" + UpdateState.Ago(u.Checked) + ")";
        }

        void CheckForUpdate()
        {
            if (!tray.CheckForUpdate()) return;
            updateNote.Text = "Checking GitHub for a newer Thurea...";
            updateRereads = 6;   // the result arrives within a minute: read it again every 10 seconds
            updateTimer.Start();
        }

        static FlowLayoutPanel CreatePage()
        {
            return new FlowLayoutPanel
            {
                FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoScroll = true,
                Dock = DockStyle.Fill, Padding = new Padding(24, 20, 24, 20)
            };
        }

        Button NavigationButton(string text, string label, int x, int width)
        {
            var button = Theme.Button(text, false);
            button.Bounds = new Rectangle(x, 2, width, 40);
            button.AccessibleName = label;
            return button;
        }

        void AddHeading(string text)
        {
            var heading = Theme.Label(text, 13f, Theme.Text, FontStyle.Bold);
            heading.Size = new Size(W, 28);
            heading.Margin = new Padding(0, 22, 0, 0);
            settings.Controls.Add(heading);
        }

        void AddSetting(string key, string label, string description)
        {
            var toggle = Theme.Check(label, Prefs.Get(key));
            toggle.Size = new Size(W, 34);
            toggle.Margin = new Padding(0, 8, 0, 0);
            toggle.AccessibleDescription = description;
            toggle.CheckedChanged += delegate { Prefs.Set(key, toggle.Checked); };
            settings.Controls.Add(toggle);
            var help = Theme.Label(description, 9f, Theme.Muted);
            help.Size = new Size(W - 60, 22);
            help.Margin = new Padding(0, 0, 0, 4);
            settings.Controls.Add(help);
        }

        void FitPage(FlowLayoutPanel page)
        {
            // Minimized, Windows reports a tiny client area: sizing now would bring the window back narrow.
            if (WindowState == FormWindowState.Minimized) return;
            int height = page.Padding.Vertical;
            foreach (Control control in page.Controls)
                if (control.Visible) height += control.Height + control.Margin.Vertical;
            int maxHeight = Screen.FromControl(this).WorkingArea.Height - (Height - ClientSize.Height);
            ClientSize = new Size(W + 48, Math.Min(height, maxHeight));
        }

        public bool OnSettings { get { return settings.Visible; } }

        void ShowSettings(bool show)
        {
            home.Visible = !show;
            settings.Visible = show;
            if (show) { FitPage(settings); back.Focus(); }
            else { Render(Status.Read()); gear.Focus(); }
        }

        protected override bool ProcessCmdKey(ref Message msg, Keys keyData)
        {
            if (settings.Visible && keyData == Keys.Escape) { ShowSettings(false); return true; }
            return base.ProcessCmdKey(ref msg, keyData);
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing) { hints.Dispose(); updateTimer.Dispose(); }
            base.Dispose(disposing);
        }

        public void Render(Status s)
        {
            // Green when protected, amber when something needs a look, plain until the first check.
            bool warn = s.Known && !s.Ok;
            head.Fill = s.Ok ? Theme.Safe : warn ? Theme.WarnSoft : Theme.Card;
            var ink = s.Ok ? Theme.OnSafe : Theme.Text;
            headline.ForeColor = line.ForeColor = version.ForeColor = ink;
            headline.Text = s.Ok ? "All safe here" : warn ? "Needs a look" : "Checking";
            line.Text = s.Ok ? "This computer is protected. Filtering stays on." : s.Line;
            logo.Shield = s.Ok ? Theme.OnSafe : warn ? Theme.Warn : Theme.Accent;
            logo.Tick = head.Fill;
            logo.Warning = warn;
            logo.Invalidate();
            version.Text = s.Version != "" ? "Thurea " + s.Version + (s.Known ? ", checked " + s.At.ToString("t") : "") : "";
            about.Text = (s.Version != "" ? "Thurea " + s.Version : "Thurea") + ", family protection that blocks ads and harmful sites";

            var v = Prefs.Get("verses") ? Verses.Today() : null;
            verseCard.Visible = v != null;
            if (v != null)
            {
                verseText.Text = "\u201c" + v[1] + "\u201d";
                var size = TextRenderer.MeasureText(verseText.Text, verseText.Font, new Size(W - 44, 1000), TextFormatFlags.WordBreak);
                verseText.Size = new Size(W - 44, size.Height + 4);
                verseRef.Text = v[0] + ", " + v[2];
                verseRef.Bounds = new Rectangle(23, verseText.Bottom + 6, W - 44, 20);
                verseCard.Height = verseRef.Bottom + 18;
            }

            RenderUpdate();
            if (home.Visible) FitPage(home);
        }
    }

    // Settings → Appearance's preview: the chosen look's background, a card and its accent.
    class ThemePreview : Control
    {
        public ThemePreview()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.SupportsTransparentBackColor, true);
            BackColor = Color.Transparent;
            AccessibleRole = AccessibleRole.Graphic;
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            float r = Theme.Expressive ? 12 : 8, w = Width - 1, h = Height - 1;
            using (var box = Theme.Round(0, 0, w, h, r))
            using (var bg = new SolidBrush(Theme.Bg))
            using (var line = new Pen(Theme.Line)) { g.FillPath(bg, box); g.DrawPath(line, box); }
            using (var card = Theme.Round(6, h * 0.45f, w * 0.45f, h * 0.55f - 6, 3))
            using (var b = new SolidBrush(Theme.Card)) g.FillPath(b, card);
            using (var bar = Theme.Round(6 + w * 0.45f + 3, h * 0.45f, w - 12 - w * 0.45f - 3, h * 0.55f - 6, 3))
            using (var b = new SolidBrush(Theme.AccentSoft)) g.FillPath(b, bar);
            using (var b = new SolidBrush(Theme.Accent)) g.FillEllipse(b, w - 16, 6, 10, 10);
        }
    }

    // The last update check (written by Thurea.ps1 -Update; the Thurea window shows the same file).
    class UpdateState
    {
        public static readonly string FilePath = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "Thurea", "update.json");
        public DateTime Checked = DateTime.MinValue;
        public string Note = "", Latest = "";

        public static UpdateState Read()
        {
            var u = new UpdateState();
            try
            {
                var d = (Dictionary<string, object>)new JavaScriptSerializer().DeserializeObject(File.ReadAllText(FilePath).TrimStart('\uFEFF'));
                object v;
                if (d.TryGetValue("checked", out v) && v != null) u.Checked = new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc).AddSeconds(Convert.ToDouble(v)).ToLocalTime();
                if (d.TryGetValue("note", out v) && v != null) u.Note = v.ToString();
                if (d.TryGetValue("latest", out v) && v != null) u.Latest = v.ToString();
            }
            catch (Exception) { }
            return u;
        }

        // As the Thurea window says it: "just now", "5 min ago", "3 h ago", "2 d ago".
        public static string Ago(DateTime t)
        {
            int m = (int)Math.Round((DateTime.Now - t).TotalMinutes);
            return m < 1 ? "just now" : m < 60 ? m + " min ago" : m < 1440 ? (int)Math.Round(m / 60.0) + " h ago" : (int)Math.Round(m / 1440.0) + " d ago";
        }
    }

    // ── Phone setup by QR code (Android device-owner provisioning) ──

    static class Lan
    {
        static readonly string[] Virtual = { "vpn", "virtual", "hyper-v", "vmware", "virtualbox", "tap-", "wireguard", "tailscale", "zerotier", "loopback", "wsl", "proton", "nord", "mullvad", "bluetooth" };

        // The address other devices on the home network reach this PC at: a private IPv4 address
        // of a Wi-Fi or Ethernet adapter that's up (never a VPN's tunnel address).
        public static string Address()
        {
            try
            {
                var best = NetworkInterface.GetAllNetworkInterfaces()
                    .Where(n => n.OperationalStatus == OperationalStatus.Up
                        && (n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 || n.NetworkInterfaceType == NetworkInterfaceType.Ethernet || n.NetworkInterfaceType == NetworkInterfaceType.GigabitEthernet)
                        && !Virtual.Any(v => (n.Description + " " + n.Name).ToLowerInvariant().Contains(v)))
                    .OrderBy(n => n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 ? 0 : 1)
                    .SelectMany(n => n.GetIPProperties().UnicastAddresses.Select(a => a.Address))
                    .FirstOrDefault(a => a.AddressFamily == AddressFamily.InterNetwork && IsPrivate(a));
                return best == null ? null : best.ToString();
            }
            catch (Exception) { return null; }
        }

        static bool IsPrivate(IPAddress a)
        {
            var b = a.GetAddressBytes();
            return b[0] == 10 || (b[0] == 172 && b[1] >= 16 && b[1] <= 31) || (b[0] == 192 && b[1] == 168);
        }

        // The Wi-Fi network this PC is connected to (its name; Windows only gives the password to Administrators).
        public static string CurrentSsid()
        {
            try
            {
                var p = new ProcessStartInfo("netsh.exe", "wlan show interfaces") { UseShellExecute = false, RedirectStandardOutput = true, CreateNoWindow = true };
                using (var proc = Process.Start(p))
                {
                    string output = proc.StandardOutput.ReadToEnd();
                    proc.WaitForExit(5000);
                    foreach (var l in output.Split('\n'))
                    {
                        var t = l.Trim();
                        if (t.StartsWith("SSID") && !t.StartsWith("SSID name") && t.Contains(":")) return t.Substring(t.IndexOf(':') + 1).Trim();
                    }
                }
            }
            catch (Exception) { }
            return "";
        }

        public static string Token()
        {
            byte[] rnd = new byte[16];
            using (var r = new RNGCryptoServiceProvider()) r.GetBytes(rnd);
            return BitConverter.ToString(rnd).Replace("-", "").ToLowerInvariant();
        }
    }

    class PhoneForm : ThureaForm
    {
        const int Port = 47824;
        HttpListener listener;
        string token, url, apkSum;
        readonly PictureBox pic = new PictureBox { SizeMode = PictureBoxSizeMode.Zoom, BackColor = Theme.Bg };
        readonly Label progress = Theme.Label("", 9.5f, Theme.Muted);
        readonly TextBox ssid = new TextBox(), pass = new TextBox { UseSystemPasswordChar = true };
        readonly CheckBox withWifi;
        // "Keep my phone": a phone in use, nothing erased. thurea.exe adopt-phone pairs with it by
        // Android's Wireless debugging QR (or USB) and does the setup; this window shows its progress.
        readonly List<Control> resetControls = new List<Control>();
        readonly Panel keepPanel = new Panel { BackColor = Color.Transparent };
        readonly PictureBox keepPic = new PictureBox { SizeMode = PictureBoxSizeMode.Zoom, BackColor = Theme.Bg };
        readonly Label keepProgress = Theme.Label("", 10f, Theme.Text, FontStyle.Bold);
        readonly Button keepTab = Theme.Button("Keep my phone", false), resetTab = Theme.Button("Reset phone", false);
        Process adopt;
        List<string> pendingRows = new List<string>();

        public PhoneForm()
        {
            Text = "Set up a phone with Thurea";
            ClientSize = new Size(520, 800);

            var logo = new LogoView { Bounds = new Rectangle(230, 16, 60, 60) };
            Controls.Add(logo);
            var title = Theme.Label("Set up a phone", Theme.Heading(18f), Theme.Text, FontStyle.Bold);
            title.TextAlign = ContentAlignment.MiddleCenter; title.Bounds = new Rectangle(0, 76, 520, 40);
            Controls.Add(title);
            pic.Bounds = new Rectangle(116, 116, 288, 288);
            Controls.Add(pic);
            var steps = Theme.Label("This path is only for a new phone, or one you are willing to wipe. A reset erases that phone.\n\n"
                + "1. On the first Welcome screen, tap the same spot 6 times.\n"
                + "2. Scan this code. Thurea installs from this PC and becomes the phone's owner before the home screen. Filtering can't be switched off.", 10.5f, Theme.Text);
            steps.TextAlign = ContentAlignment.TopLeft; steps.Bounds = new Rectangle(36, 410, 448, 144);
            Controls.Add(steps);
            progress.TextAlign = ContentAlignment.TopCenter; progress.Bounds = new Rectangle(24, 556, 472, 40);
            Controls.Add(progress);

            withWifi = Theme.Check("Put this Wi-Fi in the code, so the phone joins it by itself", true);
            withWifi.Font = new Font("Segoe UI", 10f);
            withWifi.Bounds = new Rectangle(40, 598, 440, 34);
            Controls.Add(withWifi);
            var l1 = Theme.Label("Wi-Fi name", 9.5f, Theme.Muted); l1.Bounds = new Rectangle(40, 638, 120, 24); Controls.Add(l1);
            ssid.Bounds = new Rectangle(170, 636, 300, 26); ssid.Text = Lan.CurrentSsid(); Controls.Add(ssid);
            var l2 = Theme.Label("Wi-Fi password", 9.5f, Theme.Muted); l2.Bounds = new Rectangle(40, 672, 120, 24); Controls.Add(l2);
            pass.Bounds = new Rectangle(170, 670, 300, 26); Controls.Add(pass);
            var update = Theme.Button("Update the code", true); update.Bounds = new Rectangle(170, 708, 180, 44);
            update.Click += delegate { MakeCode(); };
            Controls.Add(update);
            withWifi.CheckedChanged += delegate { ssid.Enabled = pass.Enabled = withWifi.Checked; MakeCode(); };
            var note = Theme.Label("The password only goes into the code on screen; it isn't saved. The download stops when this window closes.", 8.5f, Theme.Muted);
            note.TextAlign = ContentAlignment.TopCenter; note.Bounds = new Rectangle(24, 760, 472, 40);
            Controls.Add(note);

            // Mode tabs: everything above belongs to "Reset phone" and moves down under them.
            foreach (Control c in Controls) if (c != logo && c != title) { c.Top += 56; resetControls.Add(c); }
            ClientSize = new Size(520, 890);
            keepTab.Bounds = new Rectangle(40, 116, 214, 44);
            resetTab.Bounds = new Rectangle(266, 116, 214, 44);
            resetTab.Click += delegate { SetMode(false); };
            keepTab.Click += delegate { SetMode(true); };
            Controls.Add(keepTab); Controls.Add(resetTab);

            keepPanel.Bounds = new Rectangle(0, 168, 520, 720);
            keepPic.Bounds = new Rectangle(115, 0, 290, 290);
            keepPanel.Controls.Add(keepPic);
            keepProgress.TextAlign = ContentAlignment.TopCenter; keepProgress.Bounds = new Rectangle(24, 300, 472, 48);
            keepPanel.Controls.Add(keepProgress);
            var keepSteps = Theme.Label(
                "Keep my phone is the usual path. Nothing is erased.\n\n"
              + "1.  On the phone: Settings → About phone → tap Build number 7 times. Android needs this. Or plug it in by USB and skip to 3.\n\n"
              + "2.  Settings → System → Developer options → Wireless debugging → Pair device with QR code.\n\n"
              + "3.  Scan this code. Thurea becomes the phone's owner. You sign back in on the phone. Filtering stays on and can't be switched off.", 11f, Theme.Text);
            keepSteps.Bounds = new Rectangle(36, 354, 448, 210);
            keepPanel.Controls.Add(keepSteps);
            var keepNote = Theme.Label("Nothing on the phone is erased: apps, photos and settings stay. You enter passwords on the phone; Thurea never types or sees them. "
                + "Needs Android's platform tools (adb) on this PC.", 9f, Theme.Muted);
            keepNote.TextAlign = ContentAlignment.TopCenter; keepNote.Bounds = new Rectangle(24, 572, 472, 64);
            keepPanel.Controls.Add(keepNote);
            keepPanel.Visible = false;
            Controls.Add(keepPanel);

            Shown += delegate { if (Prefs.Get("animation")) logo.Play(); };
            Start();
        }

        public void SetMode(bool keep)
        {
            foreach (var c in resetControls) c.Visible = !keep;
            keepPanel.Visible = keep;
            resetTab.BackColor = keep ? Theme.AccentSoft : Theme.Accent; resetTab.ForeColor = keep ? Theme.Text : Theme.AccentInk;
            keepTab.BackColor = keep ? Theme.Accent : Theme.AccentSoft; keepTab.ForeColor = keep ? Theme.AccentInk : Theme.Text;
            if (keep && adopt == null) StartAdopt();
        }

        void StartAdopt()
        {
            string exe = Path.Combine(Paths.Home, "thurea.exe");
            keepProgress.Text = "Preparing the pairing code...";
            pendingRows = new List<string>();
            try
            {
                var psi = new ProcessStartInfo(exe, "adopt-phone --tray --apk \"" + Paths.Apk + "\"")
                { UseShellExecute = false, RedirectStandardOutput = true, RedirectStandardError = true, CreateNoWindow = true, StandardOutputEncoding = Encoding.UTF8 };
                adopt = Process.Start(psi);
            }
            catch (Exception e) { keepProgress.Text = "Couldn't start Thurea's phone setup: " + e.Message; return; }
            var p = adopt;
            new Thread(() =>
            {
                string l;
                while ((l = p.StandardOutput.ReadLine()) != null) { var line = l; try { BeginInvoke((MethodInvoker)delegate { AdoptLine(line); }); } catch (Exception) { return; } }
            }) { IsBackground = true }.Start();
            new Thread(() => { try { p.StandardError.ReadToEnd(); } catch (Exception) { } }) { IsBackground = true }.Start();
        }

        static readonly Dictionary<string, string> AdoptText = new Dictionary<string, string> {
            { "found", "Found the phone. Pairing..." }, { "paired", "Paired. Connecting..." }, { "connected", "Connected to the phone" },
            { "phone", "Setting up {0}" }, { "installing", "Installing Thurea..." }, { "installed", "Thurea is installed" },
            { "signout", "Signing out for a moment: {0}. Confirm on the phone, and enter your PIN there if it asks." },
            { "signout-wait", "Signing out for a moment: {0}. Confirm on the phone, and enter your PIN there if it asks." },
            { "owner", "Thurea is in charge of the phone. Signing your accounts back in..." },
            { "owner-failed", "Thurea couldn't take charge ({0}). Signing your accounts back in." },
            { "signin", "Signing back in to {0}: enter your password or use your passkey on the phone." },
            { "signin-samsung", "Add account is open on the phone: sign back in to your Samsung account ({0})." },
            { "signedin", "{0} is back." }, { "signin-later", "{0} isn't back yet: add it later in Settings > Accounts." },
            { "apps", "Open these apps once to sign back in: {0}" },
            { "done", "All done. Thurea is in charge, your accounts are back, and Wireless debugging is off again." } };

        void AdoptLine(string l)
        {
            var f = l.Split('\t');
            if (f[0] == "m" && f.Length > 1) { pendingRows.Add(f[1]); return; }
            if (f[0] == "ready")
            {
                int n = pendingRows.Count;
                if (n > 0 && pendingRows[0].Length == n)
                {
                    var old = keepPic.Image; keepPic.Image = QrArt.Draw(pendingRows, 12, Theme.Bg, true); if (old != null) old.Dispose();
                }
                keepProgress.Text = "Waiting for the phone to scan (same Wi-Fi as this PC)";
                return;
            }
            if (f[0] == "event" && f.Length > 1)
            {
                string t;
                if (f[1] == "connected") keepPic.Visible = false;
                if (f[1] == "done" && f.Length > 2 && f[2] == "updated") keepProgress.Text = "Thurea was already in charge of this phone. It's updated.";
                else if (AdoptText.TryGetValue(f[1], out t)) keepProgress.Text = string.Format(t, f.Length > 2 ? f[2] : "");
                return;
            }
            if (f[0] == "error") keepProgress.Text = string.Join(" ", f, 1, f.Length - 1);
        }

        void Start()
        {
            if (!File.Exists(Paths.Apk)) { progress.Text = "Thurea for Android isn't on this PC (reinstall Thurea)."; return; }
            string ip = Lan.Address();
            if (ip == null) { progress.Text = "This PC isn't on a home network. Connect it to the same Wi-Fi as the phone, then open this again."; return; }
            using (var sha = SHA256.Create()) using (var f = File.OpenRead(Paths.Apk))
                apkSum = Convert.ToBase64String(sha.ComputeHash(f)).TrimEnd('=').Replace('+', '-').Replace('/', '_');
            token = Lan.Token();
            url = "http://" + ip + ":" + Port + "/" + token + "/Thurea.apk";
            try
            {
                listener = new HttpListener();
                listener.Prefixes.Add("http://+:" + Port + "/" + token + "/");
                listener.Start();
                new Thread(Serve) { IsBackground = true }.Start();
            }
            catch (Exception e) { progress.Text = "Couldn't open the download on this PC: " + e.Message; return; }
            MakeCode();
        }

        static string Json(string s)
        {
            var sb = new StringBuilder("\"");
            foreach (char c in s)
            {
                if (c == '"' || c == '\\') sb.Append('\\').Append(c);
                else if (c < 0x20) sb.Append("\\u").Append(((int)c).ToString("x4"));
                else sb.Append(c);
            }
            return sb.Append('"').ToString();
        }

        // Android's provisioning QR: a JSON object of android.app.extra.PROVISIONING_* keys (the
        // same code `thurea setup-phone` makes on Linux).
        void MakeCode()
        {
            if (url == null) return;
            const string k = "\"android.app.extra.PROVISIONING_";
            var j = new StringBuilder("{");
            j.Append(k).Append("DEVICE_ADMIN_COMPONENT_NAME\":\"com.thurea.guard/.AdminReceiver\",");
            j.Append(k).Append("DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION\":").Append(Json(url)).Append(',');
            j.Append(k).Append("DEVICE_ADMIN_PACKAGE_CHECKSUM\":").Append(Json(apkSum)).Append(',');
            j.Append(k).Append("LEAVE_ALL_SYSTEM_APPS_ENABLED\":true,");
            j.Append(k).Append("SKIP_EDUCATION_SCREENS\":true,");
            if (withWifi.Checked && ssid.Text.Trim() != "")
            {
                j.Append(k).Append("WIFI_SSID\":").Append(Json(ssid.Text.Trim())).Append(',');
                j.Append(k).Append("WIFI_SECURITY_TYPE\":").Append(pass.Text == "" ? "\"NONE\"" : "\"WPA\"").Append(',');
                if (pass.Text != "") j.Append(k).Append("WIFI_PASSWORD\":").Append(Json(pass.Text)).Append(',');
            }
            j.Append(k).Append("ADMIN_EXTRAS_BUNDLE\":{}}");
            try
            {
                var old = pic.Image;
                pic.Image = QrArt.Draw(QrCode.Encode(Encoding.UTF8.GetBytes(j.ToString())), 6, Theme.Bg, false);
                if (old != null) old.Dispose();
                progress.Text = "Waiting for the phone... (it must be on the same network as this PC)";
            }
            catch (Exception e) { progress.Text = "Couldn't make the code: " + e.Message; }
        }

        void Say(string s) { try { BeginInvoke((MethodInvoker)delegate { progress.Text = s; }); } catch (Exception) { } }

        void Serve()
        {
            while (listener != null && listener.IsListening)
            {
                HttpListenerContext c;
                try { c = listener.GetContext(); } catch (Exception) { return; }
                string who = c.Request.RemoteEndPoint.Address.ToString();
                try
                {
                    if (c.Request.Url.AbsolutePath == "/" + token + "/Thurea.apk" && (c.Request.HttpMethod == "GET" || c.Request.HttpMethod == "HEAD"))
                    {
                        Say(who + " is downloading Thurea...");
                        c.Response.ContentType = "application/vnd.android.package-archive";
                        c.Response.AddHeader("Cache-Control", "no-store");
                        using (var s = File.OpenRead(Paths.Apk))
                        {
                            c.Response.ContentLength64 = s.Length;
                            if (c.Request.HttpMethod == "GET") s.CopyTo(c.Response.OutputStream);
                        }
                        if (c.Request.HttpMethod == "GET") Say("The phone has Thurea and is setting itself up. You can close this window once it shows Thurea.");
                    }
                    else c.Response.StatusCode = 404;
                }
                catch (Exception e) { Say("The download to " + who + " broke off (" + e.Message + "); the phone will retry."); }
                finally { try { c.Response.Close(); } catch (Exception) { } }
            }
        }

        protected override void OnFormClosed(FormClosedEventArgs e)
        {
            try { if (listener != null) listener.Close(); } catch (Exception) { }
            listener = null;
            try { if (adopt != null && !adopt.HasExited) adopt.Kill(); } catch (Exception) { }
            base.OnFormClosed(e);
        }
    }

    // ── "Get Thurea on another device": a page on this PC to download Thurea for Android / Windows ──

    class ShareForm : ThureaForm
    {
        const int Port = 47824;
        HttpListener listener;
        string token;
        readonly Label status = Theme.Label("", 9.5f, Theme.Muted);

        public ShareForm()
        {
            Text = "Get Thurea on another device";
            MinimizeBox = false;
            ClientSize = new Size(440, 580);

            string ip = Lan.Address();
            if (ip == null) { AddText("This PC isn't on a home network. Connect it to the same Wi-Fi as the other device, then try again.", 20); return; }
            token = Lan.Token();
            string url = "http://" + ip + ":" + Port + "/" + token + "/";
            try
            {
                listener = new HttpListener();
                listener.Prefixes.Add("http://+:" + Port + "/" + token + "/");
                listener.Start();
                new Thread(Serve) { IsBackground = true }.Start();
            }
            catch (Exception e) { AddText("Couldn't open the page on this PC: " + e.Message, 20); return; }

            var qr = QrCode.Encode(Encoding.UTF8.GetBytes(url));
            var pic = new PictureBox { Image = qr.ToBitmap(8), SizeMode = PictureBoxSizeMode.Zoom, Bounds = new Rectangle(40, 16, 360, 360), BackColor = Color.White };
            Controls.Add(pic);
            AddText("For a phone that's already set up, or another PC: scan with its camera (same Wi-Fi as this PC). "
                + "To set up a new or reset phone fully, use \"Set up a phone\" instead.", 384);
            var link = new LinkLabel { Text = url, AutoSize = false, TextAlign = ContentAlignment.MiddleCenter, Bounds = new Rectangle(10, 466, 420, 24), LinkColor = Theme.Accent, ActiveLinkColor = Theme.Accent };
            link.LinkClicked += delegate { Clipboard.SetText(url); status.Text = "Address copied."; };
            Controls.Add(link);
            status.Bounds = new Rectangle(10, 494, 420, 44); status.TextAlign = ContentAlignment.TopCenter;
            status.Text = "The page closes when you close this window.";
            Controls.Add(status);
        }

        void AddText(string t, int y)
        {
            var l = Theme.Label(t, 10f, Theme.Text);
            l.TextAlign = ContentAlignment.TopCenter; l.Bounds = new Rectangle(16, y, 408, 76);
            Controls.Add(l);
        }

        protected override void OnFormClosed(FormClosedEventArgs e)
        {
            try { if (listener != null) listener.Close(); } catch (Exception) { }
            listener = null;
            base.OnFormClosed(e);
        }

        void Say(string s) { try { BeginInvoke((MethodInvoker)delegate { status.Text = s; }); } catch (Exception) { } }

        void Serve()
        {
            while (listener != null && listener.IsListening)
            {
                HttpListenerContext c;
                try { c = listener.GetContext(); } catch (Exception) { return; }
                try
                {
                    string path = c.Request.Url.AbsolutePath;
                    string rest = path.Length > token.Length + 2 ? path.Substring(token.Length + 2) : "";
                    string who = c.Request.RemoteEndPoint.Address.ToString();
                    if (rest == "Thurea.apk" && File.Exists(Paths.Apk)) { Say(who + " is downloading Thurea for Android"); SendFile(c, Paths.Apk, "application/vnd.android.package-archive"); }
                    else if (rest == "thurea-windows.zip" && File.Exists(Paths.WinZip)) { Say(who + " is downloading Thurea for Windows"); SendFile(c, Paths.WinZip, "application/zip"); }
                    else if (rest == "") { SendPage(c); Say(who + " opened the page"); }
                    else { c.Response.StatusCode = 404; }
                }
                catch (Exception) { }
                finally { try { c.Response.Close(); } catch (Exception) { } }
            }
        }

        static void SendFile(HttpListenerContext c, string f, string type)
        {
            c.Response.ContentType = type;
            c.Response.AddHeader("Content-Disposition", "attachment; filename=\"" + Path.GetFileName(f) + "\"");
            using (var s = File.OpenRead(f)) { c.Response.ContentLength64 = s.Length; s.CopyTo(c.Response.OutputStream); }
        }

        static void SendPage(HttpListenerContext c)
        {
            string html = "<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><title>Thurea</title>"
                + "<style>body{font-family:system-ui,sans-serif;margin:0;padding:24px;background:#16121f;color:#f3effc}h1{font-size:28px}"
                + "a.b{display:block;margin:14px 0;padding:18px;border-radius:999px;background:#b9a6ff;color:#1f1247;text-decoration:none;font-size:18px;text-align:center;font-weight:600}"
                + "p{color:#d9d0ea;line-height:1.45}.n{font-size:15px;color:#b9aecd}</style></head><body><h1>Thurea</h1>"
                + "<p>Family protection that blocks ads and harmful sites. Choose this device:</p>"
                + (File.Exists(Paths.Apk) ? "<a class=b href='Thurea.apk'>Thurea for Android</a><p class=n>Open the downloaded file and allow installing from your browser if Android asks. "
                    + "For full protection on a new or reset phone, use <i>Set up a phone</i> in Thurea on the PC instead.</p>" : "")
                + (File.Exists(Paths.WinZip) ? "<a class=b href='thurea-windows.zip'>Thurea for Windows</a><p class=n>Unzip it on the PC, then right-click <b>Install Thurea.cmd</b> and choose <b>Run as administrator</b>.</p>" : "")
                + "</body></html>";
            byte[] b = Encoding.UTF8.GetBytes(html);
            c.Response.ContentType = "text/html; charset=utf-8";
            c.Response.ContentLength64 = b.Length;
            c.Response.OutputStream.Write(b, 0, b.Length);
        }
    }
}
