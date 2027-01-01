package ch.framedev.ui;

import ch.framedev.config.Yaml;
import javax.swing.SwingUtilities;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/** Diagnostic only: isolate a longest-line edit from a shorter-line edit in the same editor. */
public final class LongestLineEditProbe {
    public static void main(String[] args)throws Exception{
        if(args.length!=1)throw new IllegalArgumentException("Pass a new dedicated fixture directory");
        Path root=Path.of(args[0]).toAbsolutePath().normalize();
        if(Files.exists(root))throw new IllegalArgumentException("Fixture must be new");
        Files.createDirectories(root);
        System.setProperty("user.home",Files.createDirectory(root.resolve("home")).toString());
        Yaml.install();
        Path settings=Yaml.HOME.resolve("settings.yml");var config=Yaml.read(settings);
        config.data().put("languageServers",false);
        config.data().put("autoUpdateLanguageServers",false);
        config.data().put("autoUpdateExtensions",false);
        config.data().put("restoreSession",false);
        config.save(settings);
        String original="def uniquely_longest_function_name_for_horizontal_width_recalculation():\n"
                +"    value = 42\n".repeat(24000);
        Path file=Files.writeString(root.resolve("probe.py"),original);
        int longestOffset=10,shortOffset=original.indexOf('\n')+5;
        var editor=edt(()->new Editor(new String[0]));
        try{
            edt(()->{editor.setSize(900,650);editor.addNotify();editor.open(file);return null;});
            var area=edt(()->editor.current().area);
            var longTimes=new long[50];var shortTimes=new long[50];
            for(int pass=-5;pass<50;pass++){
                for(int step=0;step<2;step++){
                    boolean longest=(pass+step)%2==0;
                    int offset=longest?longestOffset:shortOffset;
                    long start=System.nanoTime();
                    edt(()->{area.setCaretPosition(offset);area.replaceSelection("x");area.replaceRange("",offset,offset+1);return null;});
                    if(pass>=0)(longest?longTimes:shortTimes)[pass]=System.nanoTime()-start;
                }
            }
            if(!edt(()->area.getText().equals(original))||!Files.readString(file).equals(original))
                throw new IllegalStateException("Fixture content changed");
            Arrays.sort(longTimes);Arrays.sort(shortTimes);
            System.out.printf(Locale.ROOT,"LONGEST_LINE_PERF chars=%d longest_pair_median_ms=%.2f shorter_pair_median_ms=%.2f longest_pair_p95_ms=%.2f shorter_pair_p95_ms=%.2f%n",
                    original.length(),ms(longTimes[25]),ms(shortTimes[25]),ms(longTimes[47]),ms(shortTimes[47]));
        }finally{edt(()->{editor.dispose();return null;});}
    }
    private static double ms(long nanos){return nanos/1_000_000.0;}
    private static <T>T edt(Callable<T> action)throws Exception{
        var task=new FutureTask<>(action);SwingUtilities.invokeAndWait(task);return task.get();
    }
}