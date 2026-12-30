param([switch]$ValidateOnly)
$ErrorActionPreference = 'Stop'
Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
[ComImport, Guid("43826D1E-E718-42EE-BC55-A1E261C37BFE"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface IShellItem {
    void BindToHandler(IntPtr pbc, ref Guid bhid, ref Guid riid, out IntPtr ppv);
    void GetParent(out IShellItem parent);
    void GetDisplayName(uint sigdnName, out IntPtr name);
    void GetAttributes(uint mask, out uint attributes);
    void Compare(IShellItem other, uint hint, out int order);
}
[ComImport, Guid("42F85136-DB7E-439C-85F1-E4075D135FC8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface IFileDialog {
    [PreserveSig] int Show(IntPtr owner);
    void SetFileTypes(uint count, IntPtr filters);
    void SetFileTypeIndex(uint index);
    void GetFileTypeIndex(out uint index);
    void Advise(IntPtr events, out uint cookie);
    void Unadvise(uint cookie);
    void SetOptions(uint options);
    void GetOptions(out uint options);
    void SetDefaultFolder(IShellItem folder);
    void SetFolder(IShellItem folder);
    void GetFolder(out IShellItem folder);
    void GetCurrentSelection([MarshalAs(UnmanagedType.Interface)] out IShellItem item);
    void SetFileName([MarshalAs(UnmanagedType.LPWStr)] string name);
    void GetFileName(out IntPtr name);
    void SetTitle([MarshalAs(UnmanagedType.LPWStr)] string title);
    void SetOkButtonLabel([MarshalAs(UnmanagedType.LPWStr)] string text);
    void SetFileNameLabel([MarshalAs(UnmanagedType.LPWStr)] string label);
    void GetResult([MarshalAs(UnmanagedType.Interface)] out IShellItem item);
}
public static class FrameNativePicker {
    [DllImport("shell32.dll", CharSet=CharSet.Unicode, PreserveSig=true)]
    static extern int SHCreateItemFromParsingName(string path, IntPtr context, ref Guid iid, [MarshalAs(UnmanagedType.Interface)] out IShellItem item);
    [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();
    public static bool Shown { get; private set; }
    static void SafeRelease(object value) {
        if (value != null && Marshal.IsComObject(value)) {
            try { Marshal.ReleaseComObject(value); } catch (Exception) {}
        }
    }
    // Exercise the real Shell interface, not just C# compilation.
    public static string ValidatePath(string path) {
        var iid = typeof(IShellItem).GUID;
        IShellItem item = null;
        IntPtr name = IntPtr.Zero;
        try {
            Marshal.ThrowExceptionForHR(SHCreateItemFromParsingName(path, IntPtr.Zero, ref iid, out item));
            item.GetDisplayName(0x80058000u, out name);
            return Marshal.PtrToStringUni(name);
        } finally {
            if (name != IntPtr.Zero) Marshal.FreeCoTaskMem(name);
            SafeRelease(item);
        }
    }
    public static string Pick(string start, bool folder) {
        var clsid = new Guid("DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7");
        IFileDialog dialog = (IFileDialog)Activator.CreateInstance(Type.GetTypeFromCLSID(clsid));
        IShellItem location = null, result = null;
        IntPtr text = IntPtr.Zero;
        try {
            uint options; dialog.GetOptions(out options);
            dialog.SetOptions(options | 0x40u | 0x800u | 0x8u | (folder ? 0x20u : 0x1000u));
            dialog.SetTitle(folder ? "Open Folder" : "Open File");
            dialog.SetOkButtonLabel(folder ? "Select Folder" : "Open");
            var iid = typeof(IShellItem).GUID;
            if (!String.IsNullOrEmpty(start) && SHCreateItemFromParsingName(start, IntPtr.Zero, ref iid, out location) == 0)
                dialog.SetFolder(location);
            Shown = true;
            int code = dialog.Show(GetForegroundWindow());
            if (code == unchecked((int)0x800704C7)) return "";
            if (code != 0) Marshal.ThrowExceptionForHR(code);
            try { dialog.GetResult(out result); }
            catch (COMException) { dialog.GetCurrentSelection(out result); }
            if (result == null) throw new InvalidOperationException("No filesystem item was returned.");
            result.GetDisplayName(0x80058000u, out text);
            var selected = Marshal.PtrToStringUni(text);
            if (String.IsNullOrWhiteSpace(selected)) throw new InvalidOperationException("No filesystem path was returned.");
            return selected;
        } finally {
            if (text != IntPtr.Zero) Marshal.FreeCoTaskMem(text);
            SafeRelease(result);
            if (!Object.ReferenceEquals(location,result)) SafeRelease(location);
            SafeRelease(dialog);
        }
    }
}
'@
if ($ValidateOnly) {
    $folder = [IO.Path]::GetFullPath($env:TEMP)
    $file = [IO.Path]::GetFullPath((Get-Process -Id $PID).Path)
    foreach ($path in @($folder,$file)) {
        $actual = [FrameNativePicker]::ValidatePath($path)
        if (![string]::Equals($path,$actual,[StringComparison]::OrdinalIgnoreCase)) { throw "Shell path mismatch: $actual" }
    }
    'Native picker interop and real Shell folder/file paths verified'; exit 0
}
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
try {
    $result = [FrameNativePicker]::Pick($env:FRAME_PICKER_START, ($env:FRAME_PICKER_MODE -ne 'file'))
    if ($result) { [Console]::WriteLine("FRAME_SELECTED:" + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($result))) }
    else { [Console]::WriteLine("FRAME_CANCEL") }
    exit 0
} catch {
    if ([FrameNativePicker]::Shown) {
        [Console]::WriteLine("FRAME_ERROR:" + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($_.Exception.Message)))
        exit 0
    }
    exit 2
}
