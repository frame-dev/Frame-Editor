package ch.framedev.ui;

import ch.framedev.config.Platform;
import ch.framedev.config.Runners;
import javax.swing.*;
import java.awt.FileDialog;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import java.util.function.Consumer;

/** Use the OS folder picker where available; Swing remains a reliable fallback. */
final class NativeFolders {
    private NativeFolders() {}
    static void choose(Editor editor, Path start, Consumer<Path> selected, Runnable fallback) {
        pick(editor, start, selected, fallback, true);
    }
    static void chooseFile(Editor editor, Path start, Consumer<Path> selected, Runnable fallback) {
        pick(editor, start, selected, fallback, false);
    }
    /** Native protocol: an explicit selection, cancel, or post-dialog error; never reopen on cancel. */
    record Result(Path path, boolean unavailable, String error) {}
    static Result windowsResult(int code,String output) {
        for(String line:output.lines().map(String::strip).toList()){
            if(line.equals("FRAME_CANCEL"))return new Result(null,false,null);
            if(line.startsWith("FRAME_SELECTED:") || line.startsWith("FRAME_ERROR:")){
                try{
                    String value=new String(Base64.getDecoder().decode(line.substring(line.indexOf(':')+1)),StandardCharsets.UTF_8);
                    return line.startsWith("FRAME_SELECTED:")?new Result(Path.of(value),false,null):new Result(null,false,value);
                }catch(RuntimeException ex){return new Result(null,false,"Invalid response from Windows file picker.");}
            }
        }
        return code==2?new Result(null,true,null):new Result(null,false,"Windows file picker returned no selection. Try again.");
    }
    private static void pick(Editor editor, Path start, Consumer<Path> selected, Runnable fallback, boolean folderMode) {
        if (Platform.MAC) {
            String old = System.getProperty("apple.awt.fileDialogForDirectories");
            try {
                System.setProperty("apple.awt.fileDialogForDirectories", Boolean.toString(folderMode));
                var dialog = new FileDialog(editor, folderMode ? "Open Folder" : "Open File", FileDialog.LOAD);
                if (start != null) dialog.setDirectory(start.toString());
                dialog.setVisible(true);
                if (dialog.getFile() != null) selected.accept(Path.of(dialog.getDirectory(), dialog.getFile()));
                dialog.dispose();
            } finally {
                if (old == null) System.clearProperty("apple.awt.fileDialogForDirectories");
                else System.setProperty("apple.awt.fileDialogForDirectories", old);
            }
            return;
        }
        Thread.startVirtualThread(() -> {
            try {
                List<String> command;
                boolean windows = java.io.File.separatorChar == '\\';
                if (windows) {
                    String script;
                    try (var resource = ch.framedev.config.Yaml.openResource("native/windows-picker.ps1")) {
                        script = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
                    }
                    String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
                    command = List.of("powershell.exe", "-NoProfile", "-STA", "-WindowStyle", "Hidden", "-EncodedCommand", encoded);
                } else {
                    String location = start == null ? System.getProperty("user.home") : start.toString();
                    boolean kde = System.getenv().getOrDefault("XDG_CURRENT_DESKTOP", "").toLowerCase(Locale.ROOT).contains("kde");
                    command = null;
                    for (String tool : kde ? List.of("kdialog","zenity") : List.of("zenity","kdialog")) {
                        try {
                            String resolved = Runners.executable(tool).toString();
                            if (tool.equals("zenity")) {
                                var args = new ArrayList<String>(List.of(resolved, "--file-selection", "--title=" + (folderMode ? "Open Folder" : "Open File"), "--filename=" + location + "/"));
                                if (folderMode) args.add("--directory");
                                command = args;
                            } else command = List.of(resolved, folderMode ? "--getexistingdirectory" : "--getopenfilename", location, "--title", folderMode ? "Open Folder" : "Open File");
                            break;
                        } catch (IOException ignored) {}
                    }
                    if (command == null) {
                        SwingUtilities.invokeLater(fallback);
                        return;
                    }
                }
                var builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
                builder.environment().put("FRAME_PICKER_START", start == null ? System.getProperty("user.home") : start.toString());
                builder.environment().put("FRAME_PICKER_MODE", folderMode ? "folder" : "file");
                var process = builder.start();
                String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
                int code = process.waitFor();
                if(windows){
                    Result choice=windowsResult(code,result);
                    if(choice.unavailable())SwingUtilities.invokeLater(fallback);
                    else if(choice.error()!=null)SwingUtilities.invokeLater(()->{
                        if(editor.isDisplayable())editor.notifyUser("Windows picker failed",choice.error(),true,"Use alternate picker",fallback);
                    });
                    else if(choice.path()!=null){
                        Path path=choice.path();
                        boolean valid=folderMode?Files.isDirectory(path):Files.isRegularFile(path);
                        SwingUtilities.invokeLater(()->{
                            if(!editor.isDisplayable())return;
                            if(valid)selected.accept(path);
                            else editor.status.setText("Selected path no longer exists: "+path);
                        });
                    }
                }else if (code == 0 && !result.isBlank()) {
                    Path folder = Path.of(result);
                    boolean valid=folderMode?Files.isDirectory(folder):Files.isRegularFile(folder);
                    SwingUtilities.invokeLater(() -> { if (editor.isDisplayable() && valid) selected.accept(folder); });
                } else if (code > 1) SwingUtilities.invokeLater(fallback);
            } catch (Exception ex) { SwingUtilities.invokeLater(fallback); }
        });
    }
}
