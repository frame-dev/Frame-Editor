package ch.framedev.ui;

import javafx.application.Platform;
import javafx.embed.swing.JFXPanel;
import javafx.scene.Scene;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javax.swing.*;
import java.awt.BorderLayout;
import java.nio.file.*;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Lazily embeds an opt-in active browser for an approved site. No Java object bridge. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class ActiveWebPreview extends JPanel implements AutoCloseable {
    private final ActiveWebSite site;
    private final JFXPanel panel;
    private final Path storage;
    private final JLabel locationLabel=new JLabel("Loading website...");
    private final java.util.concurrent.atomic.AtomicLong refreshSequence=new java.util.concurrent.atomic.AtomicLong();
    private final CompletableFuture<WebEngine> engine=new CompletableFuture<>();
    private volatile boolean closed;
    private void status(String message){SwingUtilities.invokeLater(()->{if(!closed)locationLabel.setText(message);});}
    private static volatile boolean runtimeStarted;
    ActiveWebPreview(Path root)throws Exception{
        super(new BorderLayout());
        site=new ActiveWebSite(root);
        try{
            storage=Files.createTempDirectory("frame-web-session-");
            panel=new JFXPanel();Platform.setImplicitExit(false);runtimeStarted=true;add(panel,BorderLayout.CENTER);
            setName("activeWebsitePreview");locationLabel.setName("activeWebsiteLocation");add(locationLabel,BorderLayout.NORTH);
            Platform.runLater(()->{
                try{
                    var view=new WebView();var e=view.getEngine();
                    e.setUserDataDirectory(storage.toFile());e.setJavaScriptEnabled(true);
                    e.setCreatePopupHandler(config->null);e.setOnAlert(event->{});e.setConfirmHandler(value->false);e.setPromptHandler(value->null);
                    e.locationProperty().addListener((property,old,url)->{
                        if(!site.owns(url)){e.getLoadWorker().cancel();status("Navigation blocked: outside the approved website.");return;}
                        String name=site.displayName(url);if(!name.isEmpty())status("Page: "+name);
                    });
                    e.getLoadWorker().stateProperty().addListener((prop,old,state)->{
                        if(state==javafx.concurrent.Worker.State.SCHEDULED)site.resetServed();
                        if(state==javafx.concurrent.Worker.State.FAILED)status("Website could not be loaded. Stop and run the trusted page again.");
                        if(state==javafx.concurrent.Worker.State.SUCCEEDED && site.owns(e.getLocation())){
                            String name=site.displayName(e.getLocation());
                            if(!name.isEmpty())status(!name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(html|htm|xhtml)$")||site.servedPage(e.getLocation())?"Page: "+name:
                                    "Page unavailable. Check the local link, then stop and run the trusted page again.");
                        }
                    });
                    panel.setScene(new Scene(view));engine.complete(e);
                    if(closed)e.load(null);
                }catch(Throwable failure){engine.completeExceptionally(failure);}
            });
        }catch(Exception|LinkageError failure){site.close();throw failure;}
    }
    void load(Path page,Map<Path,String> buffers)throws Exception{
        String url=site.page(page);site.buffers(buffers);
        engine.thenAccept(e->Platform.runLater(()->{if(!closed){if(url.equals(e.getLocation()))e.reload();else e.load(url);}}));
    }
    boolean watches(Path file){return site.watches(file);}
    void update(Map<Path,String> buffers){
        long sequence=refreshSequence.incrementAndGet();
        Thread.startVirtualThread(()->{
            boolean changed;
            synchronized(site){
                if(closed||sequence!=refreshSequence.get())return;
                changed=site.refreshBuffers(buffers);
            }
            if(changed)engine.thenAccept(e->Platform.runLater(()->{
                if(!closed&&sequence==refreshSequence.get()&&site.owns(e.getLocation()))e.reload();
            }));
        });
    }
    String diagnosticState(){
        if(closed)return "Website stopped";
        if(engine.isCompletedExceptionally())return "Browser startup failed";
        if(!engine.isDone())return "Browser starting";
        String label=locationLabel.getText();
        if(label.startsWith("Page unavailable")||label.startsWith("Website could not"))return "Local page unavailable";
        if(label.startsWith("Navigation blocked"))return "Navigation outside approved website blocked";
        return label.startsWith("Page:")?"Active local website":"Website loading";
    }
    CompletableFuture<WebEngine> engine(){return engine;}
    static void shutdownRuntime(){if(runtimeStarted)Platform.exit();}
    @Override public void close(){
        if(closed)return;closed=true;site.close();engine.thenAccept(e->Platform.runLater(()->{e.setJavaScriptEnabled(false);e.getLoadWorker().cancel();e.load(null);panel.setScene(null);}));
        // WebKit may still retain session data files until platform shutdown; the unique
        // temporary directory is never reused across preview sessions.
        storage.toFile().deleteOnExit();
    }
}
