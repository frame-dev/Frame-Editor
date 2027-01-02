package ch.framedev.editor;

import java.net.URI;
import java.nio.file.*;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

/** Only enable automatic builds for locally and explicitly declared Maven annotation processing. */
final class MavenAnnotationPolicy {
    private MavenAnnotationPolicy(){}
    static boolean enabled(String root){
        try{
            Path project=Path.of(URI.create(root)).toRealPath();
            return inspect(project,project,new HashSet<>(),0);
        }catch(Exception unavailable){return false;}
    }
    private static boolean inspect(Path scope,Path dir,Set<Path> visited,int depth){
        if(depth>5||visited.size()>=32)return false;
        try{
            if(!dir.toRealPath().startsWith(scope)||!visited.add(dir.toRealPath()))return false;
            Path pom=dir.resolve("pom.xml");
            if(!Files.isRegularFile(pom,LinkOption.NOFOLLOW_LINKS)||Files.size(pom)>1024*1024||!pom.toRealPath().startsWith(scope))return false;
            var factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
            factory.setXIncludeAware(false);factory.setExpandEntityReferences(false);
            var builder=factory.newDocumentBuilder();
            builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler(){
                @Override public void error(org.xml.sax.SAXParseException e)throws org.xml.sax.SAXException{throw e;}
                @Override public void fatalError(org.xml.sax.SAXParseException e)throws org.xml.sax.SAXException{throw e;}
            });
            Document document;
            try(var in=Files.newInputStream(pom,LinkOption.NOFOLLOW_LINKS)){document=builder.parse(in);}
            if(!"project".equals(document.getDocumentElement().getLocalName()))return false;
            if(value(document,"m2e.apt.activation","disabled")||value(document,"maven.compiler.proc","none")||value(document,"proc","none"))return false;
            if(value(document,"maven.compiler.proc","full")||value(document,"maven.compiler.proc","only")||
                nonempty(document,"annotationProcessorPaths")||nonempty(document,"annotationProcessors")||
                value(document,"artifactId","maven-processor-plugin"))return true;
            var modules=document.getElementsByTagNameNS("*","module");
            for(int i=0;i<modules.getLength()&&i<32;i++){
                String name=modules.item(i).getTextContent().strip();
                if(name.isBlank()||name.contains("$"))continue;
                Path module=dir.resolve(name).normalize();
                if(module.startsWith(scope)&&Files.isDirectory(module,LinkOption.NOFOLLOW_LINKS)&&inspect(scope,module,visited,depth+1))return true;
            }
        }catch(Exception unavailable){return false;}
        return false;
    }
    private static boolean nonempty(Document document,String tag){
        var items=document.getElementsByTagNameNS("*",tag);
        for(int i=0;i<items.getLength();i++)if(!items.item(i).getTextContent().isBlank())return true;
        return false;
    }
    private static boolean value(Document document,String tag,String value){
        var items=document.getElementsByTagNameNS("*",tag);
        for(int i=0;i<items.getLength();i++)if(value.equalsIgnoreCase(items.item(i).getTextContent().strip()))return true;
        return false;
    }
}
