package ch.framedev.ui;

import ch.framedev.extensions.ExtensionConsole;
import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** Separate console with coalesced, bounded UTF-8 output and an owned child process. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class ExtensionConsolePanel extends JPanel implements ExtensionConsole {
    static final int LIMIT=128*1024;
    private final JTextArea output=new JTextArea();
    private final JTextField input=new JTextField();
    private final JLabel state=new JLabel("Ready");
    private final JProgressBar progress=new JProgressBar();
    private final JButton stop=new JButton("Stop");
    private final Object lock=new Object();
    private final StringBuilder pending=new StringBuilder();
    private final CopyOnWriteArrayList<Consumer<String>> listeners=new CopyOnWriteArrayList<>();
    private final Runnable onClose;
    private final AtomicBoolean refreshQueued=new AtomicBoolean();
    private volatile boolean closed;
    private volatile Active active;
    private volatile String status="Ready",progressText="";
    private volatile int percent=0;
    private static final class Active {
        final CompletableFuture<Integer> result=new CompletableFuture<>();
        final BlockingQueue<String> input=new ArrayBlockingQueue<>(64);
        volatile Process process;
        final java.util.Set<ProcessHandle> ownedChildren=ConcurrentHashMap.newKeySet();
        volatile boolean stopped;
    }
    ExtensionConsolePanel(Runnable onClose){
        super(new BorderLayout(4,4));this.onClose=Objects.requireNonNull(onClose);
        setName("extensionConsole");
        output.setEditable(false);output.setName("extensionConsoleOutput");output.setLineWrap(false);
        input.setName("extensionConsoleInput");
        var top=new JPanel(new BorderLayout(4,4));top.add(state,BorderLayout.CENTER);top.add(progress,BorderLayout.EAST);
        add(top,BorderLayout.NORTH);add(new JScrollPane(output),BorderLayout.CENTER);
        var bottom=new JPanel(new BorderLayout(4,4));bottom.add(input,BorderLayout.CENTER);bottom.add(stop,BorderLayout.EAST);add(bottom,BorderLayout.SOUTH);
        stop.setEnabled(false);stop.addActionListener(e->stop());
        input.addActionListener(e->{String line=input.getText();input.setText("");if(line.length()>8192){status("Input too long");return;}
            if(running()&&!sendInput(line+"\n"))status("Process input queue full");
            for(var listener:listeners)if(!closed)try{listener.accept(line);}catch(RuntimeException failure){status("Extension input callback failed");}
        });
    }
    private static String bounded(String value,int size){Objects.requireNonNull(value);return value.length()>size?value.substring(value.length()-size):value;}
    public void append(String text){
        if(closed)return;String part=bounded(text,LIMIT);
        synchronized(lock){if(closed)return;pending.append(part);if(pending.length()>LIMIT)pending.delete(0,pending.length()-LIMIT);}
        refresh();
    }
    public void status(String message){if(!closed){status=bounded(message,512);refresh();}}
    public void progress(int value,String message){if(value<-1||value>100)throw new IllegalArgumentException("Invalid progress");if(!closed){percent=value;progressText=bounded(message,512);refresh();}}
    private void refresh(){if(closed||!refreshQueued.compareAndSet(false,true))return;SwingUtilities.invokeLater(()->{
        refreshQueued.set(false);if(closed)return;
        String text;synchronized(lock){text=pending.toString();pending.setLength(0);}
        if(!text.isEmpty()){output.append(text);int excess=output.getDocument().getLength()-LIMIT;if(excess>0)output.replaceRange("",0,excess);output.setCaretPosition(output.getDocument().getLength());}
        state.setText(status);progress.setIndeterminate(percent==-1);if(percent>=0)progress.setValue(percent);progress.setStringPainted(true);progress.setString(progressText);stop.setEnabled(running());
    });}
    public AutoCloseable onInput(Consumer<String> listener){Objects.requireNonNull(listener);synchronized(lock){if(closed)throw new IllegalStateException("Console closed");listeners.add(listener);}return ()->listeners.remove(listener);}
    public CompletableFuture<Integer> launch(ProcessSpec spec){
        Objects.requireNonNull(spec);
        Active run=new Active();
        synchronized(lock){if(closed)return CompletableFuture.failedFuture(new IllegalStateException("Console closed"));if(active!=null)return CompletableFuture.failedFuture(new IllegalStateException("Console already running"));active=run;}
        status("Starting process...");Thread.startVirtualThread(()->execute(run,spec));return run.result.copy();
    }
    private void execute(Active run,ProcessSpec spec){
        Process child=null;Thread writer=null,reader=null;Integer outcome=null;Exception problem=null;
        var readFailure=new AtomicReference<IOException>();
        try{
            if(run.stopped)throw new CancellationException("Process cancelled");
            if(!Files.isDirectory(spec.directory()))throw new IOException("Process working directory unavailable");
            var builder=new ProcessBuilder(spec.command()).directory(spec.directory().toFile()).redirectErrorStream(true);
            builder.environment().putAll(spec.environment());
            child=builder.start();run.process=child;
            rememberChildren(run,child);
            if(run.stopped||closed)throw new CancellationException("Process cancelled");
            status("Running");
            Process started=child;
            writer=Thread.startVirtualThread(()->{
                try(var stream=started.getOutputStream()){
                    while(!run.stopped&&started.isAlive()){
                        String value=run.input.poll(250,TimeUnit.MILLISECONDS);if(value!=null){stream.write(value.getBytes(StandardCharsets.UTF_8));stream.flush();}
                    }
                }catch(IOException|InterruptedException ignored){}
            });
            reader=Thread.startVirtualThread(()->{
                try(var stream=new InputStreamReader(started.getInputStream(),StandardCharsets.UTF_8)){
                    char[] buffer=new char[4096];for(int n;(n=stream.read(buffer))!=-1;)append(new String(buffer,0,n));
                }catch(IOException ex){readFailure.set(ex);}
            });
            // Track only descendants actually observed while the root is alive.
            // Waiting for the process, rather than pipe EOF, also handles a child
            // which inherits stdout and outlives its immediate parent.
            while(child.isAlive()&&!run.stopped&&!closed){
                rememberChildren(run,child);
                child.waitFor(100,TimeUnit.MILLISECONDS);
            }
            if(run.stopped||closed)throw new CancellationException("Process cancelled");
            int exit=child.exitValue();outcome=exit;
        }catch(Exception failure){problem=failure;}
        finally{
            if(child!=null){
                if(writer!=null)writer.interrupt();
                try{stopOwned(run,child);}
                catch(Exception cleanup){if(problem==null)problem=cleanup;else problem.addSuppressed(cleanup);}
                if(reader!=null)try{
                    reader.join(1000);
                    if(reader.isAlive()){reader.interrupt();child.getInputStream().close();reader.join(500);}
                    if(reader.isAlive())throw new IOException("Console output reader did not stop");
                }catch(Exception cleanup){if(problem==null)problem=cleanup;else problem.addSuppressed(cleanup);}
                if(problem==null&&readFailure.get()!=null)problem=readFailure.get();
            }
            if(problem!=null)status(run.stopped?"Stopped":"Process failed");
            else status("Process exited: "+outcome);
            synchronized(lock){if(active==run)active=null;}
            run.input.clear();refresh();
            if(problem!=null)run.result.completeExceptionally(problem);else run.result.complete(outcome);
        }
    }
    private static void rememberChildren(Active run,Process child){
        child.descendants().forEach(run.ownedChildren::add);
        // Children can spawn grandchildren after the root has exited.
        for(ProcessHandle owned:java.util.List.copyOf(run.ownedChildren))
            if(owned.isAlive())owned.descendants().forEach(run.ownedChildren::add);
    }
    private static void stopOwned(Active run,Process child)throws IOException,InterruptedException{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
        do{
            rememberChildren(run,child);
            for(ProcessHandle owned:run.ownedChildren)if(owned.isAlive())owned.destroyForcibly();
            if(child.isAlive())child.destroyForcibly();
            if(!child.isAlive()&&run.ownedChildren.stream().noneMatch(ProcessHandle::isAlive))return;
            Thread.sleep(30);
        }while(System.nanoTime()<deadline);
        throw new IOException("An owned console process did not exit");
    }
    public boolean sendInput(String text){Objects.requireNonNull(text);if(text.length()>8192)return false;Active run=active;return !closed&&run!=null&&!run.stopped&&run.input.offer(text);}
    boolean isClosed(){return closed;}
    public boolean running(){return active!=null;}
    public void stop(){Active run=active;if(run!=null){run.stopped=true;run.input.clear();status("Stopping...");}}
    public void close(){
        synchronized(lock){if(closed)return;closed=true;pending.setLength(0);listeners.clear();}
        stop();SwingUtilities.invokeLater(onClose);
    }
}
