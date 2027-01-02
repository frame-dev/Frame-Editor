package ch.framedev.ui;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.util.Locale;
import java.util.concurrent.TimeoutException;

/** Fixed, actionable summaries at the UI boundary; never echo process output or exception text. */
final class RecoveryMessage {
    private RecoveryMessage() {}
    enum Kind {
        TIMEOUT("Operation timed out. Check the connection or tool, then retry."),
        NETWORK("Network unavailable or connection failed. Check connectivity, then retry."),
        INTEGRITY("Download verification failed. Keep the existing installation and retry a verified download."),
        DOWNLOAD("Download or installation failed. Check connectivity and the configured tool, then retry."),
        SDK("Required SDK or executable unavailable. Check the selected runtime or executable in settings, then retry."),
        MISSING_FILE("Required file or directory unavailable. Check the selected project or working directory, then retry."),
        ACCESS("Access denied. Check the applicable file or executable permissions, then retry."),
        EXIT("Process exited or disconnected. Review the tool configuration and retry."),
        CANCELLED("Operation cancelled. Retry when ready."),
        UNKNOWN("Operation failed. Review the relevant configuration before retrying.");
        final String message;
        Kind(String message) { this.message=message; }
    }
    static String describe(Throwable error) {
        Kind fallback=Kind.UNKNOWN;
        Throwable current=error;
        for(int depth=0;current!=null&&depth<8;depth++,current=current.getCause()){
            if(current instanceof ch.framedev.config.WindowsSwiftSetup.SetupFailure safe)return safe.getMessage();
            if(current instanceof TimeoutException||current instanceof SocketTimeoutException||current instanceof HttpTimeoutException)return Kind.TIMEOUT.message;
            if(current instanceof UnknownHostException||current instanceof ConnectException||current instanceof NoRouteToHostException)return Kind.NETWORK.message;
            if(current instanceof AccessDeniedException)return Kind.ACCESS.message;
            if(current instanceof java.util.concurrent.CancellationException||current instanceof InterruptedException)return Kind.CANCELLED.message;
            Kind kind=classify(current.getMessage());
            if(kind!=Kind.UNKNOWN&&fallback==Kind.UNKNOWN)fallback=kind;
            if(current instanceof NoSuchFileException&&fallback==Kind.UNKNOWN)fallback=Kind.MISSING_FILE;
            if(current.getCause()==current)break;
        }
        return fallback.message;
    }
    static String describe(String detail){return classify(detail).message;}
    private static Kind classify(String detail){
        if(detail==null)return Kind.UNKNOWN;
        String text=detail.substring(0,Math.min(4096,detail.length())).toLowerCase(Locale.ROOT);
        if(text.contains("timed out")||text.contains("timeout"))return Kind.TIMEOUT;
        if(text.contains("offline")||text.contains("unknownhost")||text.contains("could not resolve host")
                ||text.contains("network is unreachable")||text.contains("connection refused")
                ||text.contains("no route to host")||text.contains("enotfound")||text.contains("eai_again")
                ||text.contains("temporary failure in name resolution"))return Kind.NETWORK;
        if(text.contains("verification failed")||text.contains("checksum mismatch")||text.contains("hash mismatch"))return Kind.INTEGRITY;
        if(text.contains("access denied")||text.contains("permission denied"))return Kind.ACCESS;
        if(text.contains("cannot run program")||text.contains("no configured command")
                ||text.contains("no compatible language server executable")||text.contains("executable missing")
                ||text.contains("configured executable")||text.contains("sdk not found")||text.contains("sdk missing")||text.contains("install the .net sdk")||text.contains("install the dart sdk")||text.contains("sdk unavailable")||text.contains("node.js/npm not found")||text.contains("install swift")
                ||text.contains("install go ")||text.contains("install ruby")||text.contains("developer tools unavailable")
                ||text.contains("matching runtime")||text.contains("interpreter needs attention"))return Kind.SDK;
        if(text.contains("working directory does not exist")||text.contains("missing file:"))return Kind.MISSING_FILE;
        if(text.contains("process exited")||text.contains("connection closed")||text.contains("connection lost")
                ||text.contains("server disconnected"))return Kind.EXIT;
        if(text.contains("download")||text.contains("installation failed"))return Kind.DOWNLOAD;
        if(text.contains("cancelled")||text.contains("canceled"))return Kind.CANCELLED;
        return Kind.UNKNOWN;
    }
    static String progress(String value){
        if(value==null||value.isBlank())return "";
        if(value.startsWith("Error:"))return "Error: "+describe(value);
        if(value.startsWith("Language server stopped:"))return "Stopped; retry required";
        if(value.startsWith("Language server restarting"))return "Reconnecting automatically";
        if(value.startsWith("Interpreter needs attention:"))return "Interpreter needs attention";
        return switch(value){
            case "Starting language server","Ready","Connected","Indexing project","Refreshing Java project" -> value;
            default -> "Language server working";
        };
    }
}