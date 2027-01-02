package ch.framedev.ui;

import ch.framedev.extensions.ProjectRunner;
import java.util.*;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.function.Consumer;

/** Per-launch, bounded serial dispatcher. Terminal reader never waits on third-party callbacks. */
final class RunnerEvents {
    private final ProjectRunner runner;
    private final ProjectRunner.Request request;
    private final Consumer<List<ProjectRunner.Diagnostic>> diagnostics;
    private final LinkedBlockingDeque<ProjectRunner.Event> queue=new LinkedBlockingDeque<>(512);
    private final StringBuilder line=new StringBuilder();
    private final Thread dispatcher;
    private volatile boolean stopped;
    private boolean finished, readEnded, exitObserved, launched, stopRequested;
    private Integer exitCode;
    private ProjectRunner.Phase phase=ProjectRunner.Phase.PREPARING;
    synchronized String diagnosticState(){
        return switch(phase){
            case FAILED -> "Failed to start";
            case FINISHED -> exitCode==null?"Finished":(exitCode==0?"Finished successfully":"Exited with code "+exitCode);
            case CANCELLED -> "Cancelled";
            case STOP_REQUESTED -> "Stopping";
            case STARTED, OUTPUT -> "Running";
            default -> "Preparing";
        };
    }
    RunnerEvents(ProjectRunner runner,ProjectRunner.Request request,Consumer<List<ProjectRunner.Diagnostic>> diagnostics){
        this.runner=runner;this.request=request;this.diagnostics=diagnostics;
        dispatcher=Thread.ofVirtual().unstarted(this::dispatch);
        dispatcher.start();
        event(ProjectRunner.Phase.PREPARING,"",null);
    }
    private void dispatch(){
        try{
            while(!stopped){
                var next=queue.take();
                if(stopped)return;
                try {
                    var result=runner.onEvent(next);
                    if(!stopped&&result!=null&&!result.isEmpty())diagnostics.accept(result.stream().filter(Objects::nonNull).limit(100).toList());
                }catch(Exception|LinkageError|ServiceConfigurationError|AssertionError ignored){ /* A hook cannot break execution. */ }
                if(next.phase()==ProjectRunner.Phase.FINISHED||next.phase()==ProjectRunner.Phase.CANCELLED||next.phase()==ProjectRunner.Phase.FAILED)return;
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
    }
    synchronized void event(ProjectRunner.Phase phase,String text,Integer code){
        if(stopped||finished)return;
        if(phase!=ProjectRunner.Phase.OUTPUT)this.phase=phase;
        var value=new ProjectRunner.Event(request,phase,text,code);
        if(phase==ProjectRunner.Phase.OUTPUT){queue.offer(value);return;}
        while(!queue.offer(value)){var oldestOutput=queue.stream().filter(e->e.phase()==ProjectRunner.Phase.OUTPUT).findFirst().orElse(null);if(oldestOutput!=null)queue.remove(oldestOutput);else queue.poll();}
        if(phase==ProjectRunner.Phase.FINISHED||phase==ProjectRunner.Phase.CANCELLED||phase==ProjectRunner.Phase.FAILED)finished=true;
    }
    synchronized void started(){if(!launched){launched=true;event(ProjectRunner.Phase.STARTED,"",null);}}
    synchronized void stopRequested(){if(!stopRequested&&!finished){stopRequested=true;event(ProjectRunner.Phase.STOP_REQUESTED,"",null);}}
    synchronized void output(char[] chars,int offset,int length){
        if(stopped||finished)return;
        for(int i=offset;i<offset+length;i++){
            char c=chars[i];
            if(c=='\n'){emitLine();continue;}
            if(c!='\r')line.append(c);
            if(line.length()>=8192)emitLine();
        }
    }
    private void emitLine(){if(!line.isEmpty()){event(ProjectRunner.Phase.OUTPUT,line.toString(),null);line.setLength(0);}}
    synchronized void readerEnded(){readEnded=true;finishWhenReady();}
    synchronized void exited(int code){
        if(stopped||finished)return;
        exitObserved=true;exitCode=code;finishWhenReady();
        // Some PTY implementations do not issue EOF until the widget closes.
        if(!finished)Thread.startVirtualThread(()->{try{Thread.sleep(1500);}catch(InterruptedException e){Thread.currentThread().interrupt();}synchronized(this){readEnded=true;finishWhenReady();}});
    }
    private void finishWhenReady(){
        if(exitObserved&&readEnded&&!finished){emitLine();event(stopRequested?ProjectRunner.Phase.CANCELLED:ProjectRunner.Phase.FINISHED,"",exitCode);}
    }
    synchronized void cancel(){stopRequested();emitLine();event(ProjectRunner.Phase.CANCELLED,"",null);}
    synchronized void fail(String message){emitLine();event(ProjectRunner.Phase.FAILED,message,null);}
    synchronized void disable(){
        if(stopped)return;
        stopped=true;
        queue.clear();
        queue.offer(new ProjectRunner.Event(request,ProjectRunner.Phase.CANCELLED,"Extension disabled",null));
        // Unload must release cooperative blocking callbacks too. A third-party
        // callback ignoring interruption cannot be forcibly stopped safely.
        dispatcher.interrupt();
    }
}
