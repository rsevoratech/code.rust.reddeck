Add-Type -TypeDefinition @'
using System; using System.Drawing; using System.Runtime.InteropServices; using System.Text; using System.Threading;
public static class Hidden {
  [StructLayout(LayoutKind.Sequential, CharSet=CharSet.Unicode)] struct SI { public int cb; public string a, desk, c; public int x,y,w,h,cx,cy,fill,flags; public short show, r2; public IntPtr r, i, o, e; }
  [StructLayout(LayoutKind.Sequential)] struct PI { public IntPtr p, t; public int pid, tid; }
  [StructLayout(LayoutKind.Sequential)] struct R { public int l,t,r,b; }
  [DllImport("user32", CharSet=CharSet.Unicode, SetLastError=true)] static extern IntPtr CreateDesktopW(string n, IntPtr a, IntPtr b, int f, uint acc, IntPtr s);
  [DllImport("kernel32", CharSet=CharSet.Unicode, SetLastError=true)] static extern bool CreateProcessW(string a, StringBuilder c, IntPtr p, IntPtr t, bool inh, int fl, IntPtr env, string dir, ref SI s, out PI pi);
  [DllImport("user32", SetLastError=true)] static extern bool SetThreadDesktop(IntPtr d);
  [DllImport("user32", CharSet=CharSet.Unicode)] static extern IntPtr FindWindowW(string c, string t);
  [DllImport("user32")] static extern bool PrintWindow(IntPtr h, IntPtr dc, int f);
  [DllImport("user32")] static extern bool GetWindowRect(IntPtr h, out R r);
  [DllImport("user32")] static extern IntPtr SendMessageW(IntPtr h, int m, IntPtr w, IntPtr l);
  [DllImport("user32")] static extern IntPtr SetThreadDpiAwarenessContext(IntPtr c);
  static IntPtr desk;
  // One for each run, so that two tests side by side do not press each other's windows.
  static readonly string name = "RedDeckTest" + System.Diagnostics.Process.GetCurrentProcess().Id;
  public static int Start(string cmd) {
    if (desk == IntPtr.Zero) desk = CreateDesktopW(name, IntPtr.Zero, IntPtr.Zero, 0, 0x10000000, IntPtr.Zero);
    var s = new SI(); s.cb = Marshal.SizeOf(s); s.desk = name; PI p;
    if (!CreateProcessW(null, new StringBuilder(cmd), IntPtr.Zero, IntPtr.Zero, false, 0x08000000, IntPtr.Zero, null, ref s, out p)) throw new System.ComponentModel.Win32Exception();
    return p.pid;
  }
  public static string Picture(string file, int click) {
    string res = "no window";
    var t = new Thread(() => { SetThreadDesktop(desk); SetThreadDpiAwarenessContext((IntPtr)(-4));
      IntPtr h = FindWindowW("RedDeckWindow", null); if (h == IntPtr.Zero) return;
      if (click != 0) SendMessageW(h, 0x111, (IntPtr)click, IntPtr.Zero);
      R r; GetWindowRect(h, out r); using (var b = new Bitmap(r.r-r.l, r.b-r.t)) { using (var g = Graphics.FromImage(b)) { IntPtr dc = g.GetHdc(); PrintWindow(h, dc, 0); g.ReleaseHdc(dc); } b.Save(file); res = b.Width + "x" + b.Height; } });
    t.Start(); t.Join(); return res;
  }
}
'@ -ReferencedAssemblies System.Drawing
