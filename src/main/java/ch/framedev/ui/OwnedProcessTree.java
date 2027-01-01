package ch.framedev.ui;

import java.util.*;
import java.util.concurrent.TimeUnit;

/** Tracks only a launched process and descendants actually observed while it is alive.
 * No process-name scanning, global taskkill, or PID-based guesses. */
final class OwnedProcessTree implements AutoCloseable {
    record StopResult(boolean complete,List<Long> remaining) {}
    private final Process process;
    private final ProcessHandle root;
    private final Set<ProcessHandle> children=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Object stopLock=new Object();
    private final Thread observer;
    private volatile boolean closed;
    private volatile boolean inspectionFailed;
    OwnedProcessTree(Process process){
        this.process=Objects.requireNonNull(process);
        ProcessHandle handle=null;
        try{handle=process.toHandle();}catch(RuntimeException unsupported){inspectionFailed=true;}
        root=handle;
        capture();
        observer=Thread.startVirtualThread(()->{
            try{
                while(!closed&&process.isAlive()){
                    Thread.sleep(100);capture();
                }
                if(!closed)capture();
            }catch(InterruptedException ignored){Thread.currentThread().interrupt();}
        });
    }
    private void capture(){
        if(root==null)return;
        try{
            if(root.isAlive())children.addAll(root.descendants().toList());
            for(var child:List.copyOf(children))if(child.isAlive())children.addAll(child.descendants().toList());
        }catch(RuntimeException denied){inspectionFailed=true;}
    }
    private List<ProcessHandle> liveChildren(){return children.stream().filter(ProcessHandle::isAlive).toList();}
    boolean hasLiveProcesses(){return process.isAlive()||!liveChildren().isEmpty();}
    private static void terminateChildren(List<ProcessHandle> handles,boolean force){
        for(var child:handles.reversed())if(child.isAlive())try{
            if(force)child.destroyForcibly();else child.destroy();
        }catch(RuntimeException ignored){}
    }
    /** Bounded common deadlines; may run only on a worker/shutdown thread. */
    StopResult stop(){synchronized(stopLock){return stopOwned();}}
    private StopResult stopOwned(){
        capture();
        terminateChildren(liveChildren(),false);
        // Observe children spawned during initial termination before the root exits.
        capture();
        try{if(process.isAlive())process.destroy();}catch(RuntimeException ignored){}
        long graceful=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(700);
        try{
            while(hasLiveProcesses()&&System.nanoTime()<graceful){
                capture();terminateChildren(liveChildren(),false);Thread.sleep(25);
            }
            capture();terminateChildren(liveChildren(),true);
            try{if(process.isAlive())process.destroyForcibly();}catch(RuntimeException ignored){}
            long hard=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while(hasLiveProcesses()&&System.nanoTime()<hard){
                capture();terminateChildren(liveChildren(),true);Thread.sleep(25);
            }
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
            terminateChildren(liveChildren(),true);
            try{if(process.isAlive())process.destroyForcibly();}catch(RuntimeException ignored){}
        }
        var remaining=new ArrayList<Long>();
        if(process.isAlive())try{remaining.add(process.pid());}catch(RuntimeException ignored){}
        liveChildren().forEach(child->remaining.add(child.pid()));
        return new StopResult(!inspectionFailed&&!hasLiveProcesses(),List.copyOf(remaining));
    }
    @Override public void close(){closed=true;observer.interrupt();}
}
