package ch.framedev.ui;

import ch.framedev.config.Yaml;
import javax.swing.*;

import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Short same-machine native idle sampling with an isolated profile and a fixed 256 MiB heap. */
public final class IdleResourceProbe {
    private static <T> T edt(Callable<T> work) throws Exception {
        var task = new FutureTask<>(work);
        SwingUtilities.invokeAndWait(task);
        return task.get(30, TimeUnit.SECONDS);
    }
    private static long cpu() { return ((com.sun.management.OperatingSystemMXBean)java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime(); }
    private static double heap() { var r=Runtime.getRuntime(); return (r.totalMemory()-r.freeMemory())/1048576.0; }
    private static Object field(Object object, String name) throws Exception {
        Field f=object.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(object);
    }
    public static void main(String[] args) throws Exception {
        Path root=Files.createDirectories(Path.of(args[0]).toAbsolutePath());
        System.setProperty("user.home",Files.createDirectories(root.resolve("home")).toString());
        Yaml.install();
        Path prefs=Yaml.HOME.resolve("settings.yml");
        var config=Yaml.read(prefs);
        config.data().put("languageServers",false);
        config.data().put("autoUpdateLanguageServers",false);
        config.data().put("restoreSession",false);
        config.save(prefs);
        var projects=new ArrayList<Path>();
        var files=new ArrayList<Path>();
        String content="plain text content 0123456789\n".repeat(300);
        for(int i=0;i<4;i++) projects.add(Files.createDirectories(root.resolve("project-"+i)));
        for(int i=0;i<24;i++) files.add(Files.writeString(projects.getFirst().resolve("tab-"+i+".txt"),content+i));
        Editor editor=edt(()->new Editor(new String[0]));
        var ticks=new AtomicInteger();
        javax.swing.Timer timer;
        try {
            timer=edt(()->{
                editor.setSize(900,650); editor.folder(projects.getFirst());
                for(Path file:files)editor.open(file);
                if(editor.documents.size()!=24)throw new IllegalStateException("Missing tabs");
                editor.startSession(false); editor.setVisible(true);
                var indicator=(MemoryIndicator)field(editor,"memory");
                var t=(javax.swing.Timer)field(indicator,"timer");
                t.addActionListener(e->ticks.incrementAndGet());
                return t;
            });
            for(int i=1;i<=3;i++){Path project=projects.get(i);edt(()->{editor.folder(project);return null;});}
            // Native window settles before sampling; retain real session recovery.
            Thread.sleep(1800);
            for(String phase:List.of("visible","hidden","restored")){
                edt(()->{editor.setVisible(!phase.equals("hidden"));return null;});
                Thread.sleep(350);
                int before=ticks.get();long cpuStart=cpu(),start=System.nanoTime();double heapStart=heap();
                Thread.sleep(4700);
                int delta=ticks.get()-before;
                double millis=(System.nanoTime()-start)/1e6;
                if(edt(()->editor.documents.size())!=24)throw new IllegalStateException("Missing retained tabs");
                System.out.printf(Locale.ROOT,"IDLE_PERF phase=%s samples=%d cpu_ms=%.2f wall_ms=%.2f heap_start_mib=%.2f heap_end_mib=%.2f max_heap_mib=%.2f %n",phase,delta,(cpu()-cpuStart)/1e6,millis,heapStart,heap(),Runtime.getRuntime().maxMemory()/1048576.0);
            }
            edt(()->{for(int i=0;i<files.size();i++){Path file=files.get(i).toRealPath();String expected=content+i;if(editor.documents.values().stream().noneMatch(tab->file.equals(tab.path)&&expected.equals(tab.area.getText())))throw new IllegalStateException("Buffer changed: "+file.getFileName());}return null;});
            String session=Files.readString(Yaml.HOME.resolve("session.json"));
            if(!session.contains("project-3")||!session.contains("tab-23.txt"))throw new IllegalStateException("Missing session content");
        } finally { edt(()->{editor.dispose();return null;}); }
        if(edt(timer::isRunning))throw new IllegalStateException("Timer retained after dispose");
        Thread.sleep(150);
        long remaining=ProcessHandle.current().descendants().filter(ProcessHandle::isAlive).count();
        if(remaining!=0)throw new IllegalStateException("Owned child remained: "+remaining);
        System.out.println("IDLE_CLEANUP tabs=24 switches=3 owned_children_remaining="+remaining+" timer_running=0");
    }
}
