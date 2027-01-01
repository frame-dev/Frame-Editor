import com.sun.source.tree.*;
import com.sun.source.util.*;
import javax.lang.model.element.Modifier;
import javax.tools.*;
import java.nio.file.*;
import java.util.*;

public class PrivateAudit {
 public static void main(String[] args)throws Exception {
   var compiler=ToolProvider.getSystemJavaCompiler();
   try(var fm=compiler.getStandardFileManager(null,Locale.ROOT,null)){
      var task=(JavacTask)compiler.getTask(null,fm,null,List.of("-proc:none"),null,fm.getJavaFileObjectsFromStrings(Files.readAllLines(Path.of(args[0]))));
      var trees=Trees.instance(task);
      for(var unit:task.parse()){
          var positions=trees.getSourcePositions();
          new TreePathScanner<Void,Void>(){
              public Void visitMethod(MethodTree method,Void unused){
                   if(method.getReturnType()!=null&&method.getModifiers().getFlags().contains(Modifier.PRIVATE)&&method.getModifiers().getAnnotations().isEmpty()){
                       long start=positions.getStartPosition(unit,method),end=positions.getEndPosition(unit,method);
                       System.out.printf("%s\t%s\t%d\t%d%n",Path.of(unit.getSourceFile().toUri()),method.getName(),unit.getLineMap().getLineNumber(start),unit.getLineMap().getLineNumber(end));
                   }
                   return super.visitMethod(method,unused);
              }
          }.scan(unit,null);
      }
   }
 }
}
