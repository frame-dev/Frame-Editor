package fixture;
import java.util.Set;
import javax.annotation.processing.*;
import javax.lang.model.*;
import javax.lang.model.element.*;
@SupportedAnnotationTypes("*")
@SupportedSourceVersion(SourceVersion.RELEASE_8)
public class Generate extends AbstractProcessor {
    private boolean done;
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        if (!done && !round.processingOver()) {
            done = true;
            try (java.io.Writer w = processingEnv.getFiler().createSourceFile("demo.Generated").openWriter()) {
                w.write("package demo; public class Generated { public static String value() { return \"Hello from annotation processing\"; } }");
            } catch (java.io.IOException err) { throw new RuntimeException(err); }
        }
        return false;
    }
}
