package ch.framedev.extensions.pythonformat;
import ch.framedev.extensions.*;
import ch.framedev.editor.SourceFormatter;
public final class PythonFormatting implements FrameExtension {
 public String id(){return "frame.python-formatting";}
 public String name(){return "Python Formatting";}
 public void activate(ExtensionContext context){
  context.registerProvisioner("ruff","Python Formatting (Ruff)",SourceFormatter::preparePythonFormatter);
  context.registerFormatter("python","Python Formatting (Ruff)",(source,width)->SourceFormatter.pythonFormat(source,true));
 }
}
