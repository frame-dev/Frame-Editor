package ch.framedev.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class PortableProfileTest {
    @Test void roundTripVersionAndNoOverwrite(@TempDir Path root)throws Exception{
        var portable=new PortableProfile("Development",new ProfilePreferences(Map.of("theme","Nord","wordWrap",true),Map.of("save","ctrl S")));
        var file=root.resolve("development.frame-profile.json");
        portable.writeNew(file);
        assertEquals(portable,PortableProfile.read(file));
        assertThrows(IOException.class,()->portable.writeNew(file));
        assertEquals(portable,PortableProfile.read(file));
        assertFalse(portable.json().contains("trusted"));
        assertFalse(portable.json().contains("extensions"));
    }
    @Test void strictFormatRejectsDuplicatesUnknownTypesAndOversizedContent(){
        String valid=new PortableProfile("Dev",ProfilePreferences.EMPTY).json();
        assertThrows(IOException.class,()->PortableProfile.parse(valid.replace("\"schema\": 1","\"schema\": 2")));
        assertThrows(IOException.class,()->PortableProfile.parse(valid.replace("\"schema\": 1","\"schema\": 1, \"schema\": 1")));
        assertThrows(IOException.class,()->PortableProfile.parse(valid.replace("\"name\": \"Dev\"","\"name\": \"Dev\", \"trust\": {}")));
        assertThrows(IOException.class,()->PortableProfile.parse(valid.replace("\"settings\": {}","\"settings\": {\"token\":\"private\"}")));
        assertThrows(IOException.class,()->PortableProfile.parse(valid+"{}"));
        assertThrows(IOException.class,()->PortableProfile.parse(" ".repeat(PortableProfile.LIMIT+1)));
    }
    @Test void compatiblePrimitiveExtensionSettingsCanRoundTripButSensitiveFieldsCannot()throws Exception{
        var p=new PortableProfile("Dev",ProfilePreferences.EMPTY,Map.of("demo.owner",Map.of("flag",true,"count",4)));
        assertEquals(p,PortableProfile.parse(p.json()));
        assertThrows(IllegalArgumentException.class,()->new PortableProfile("Dev",ProfilePreferences.EMPTY,Map.of("demo.owner",Map.of("tokenCount",7))));
        assertThrows(IllegalArgumentException.class,()->new PortableProfile("Dev",ProfilePreferences.EMPTY,Map.of("demo.owner",Map.of("text","private"))));
        assertThrows(IOException.class,()->PortableProfile.parse(p.json().replace("\"count\": 4","\"count\": 4.5")));
    }
    @Test void rejectsPrivateDataAndUntrustedNamesByDefault()throws Exception{
        String json=new PortableProfile("Dev",ProfilePreferences.EMPTY).json();
        for(String key:new String[]{"credentials","tokens","privateChats","accountSessions","executablePaths","trustApprovals","enabledExtensions"})
            assertThrows(IOException.class,()->PortableProfile.parse(json.replace("\"name\": \"Dev\"","\"name\": \"Dev\", \""+key+"\": {}")),key);
        for(String illegal:new String[]{"<html>bad","C:/private","folder\\secret"})
            assertThrows(IllegalArgumentException.class,()->new PortableProfile(illegal,ProfilePreferences.EMPTY));
        assertThrows(IllegalArgumentException.class,()->new PortableProfile("Dev",new ProfilePreferences(Map.of("theme","/home/private/theme.yml"),null)));
        assertThrows(IllegalArgumentException.class,()->new PortableProfile("Dev",ProfilePreferences.EMPTY,Map.of("demo.owner",Map.of("privateChatCount",1))));
        assertFalse(PortableProfile.portableExtensionId("api-key"));
        assertTrue(PortableProfile.portableExtensionId("logFileEvents"));
    }
    @Test void neverReadsOrOverwritesSymbolicLink(@TempDir Path root)throws Exception{
        var target=Files.writeString(root.resolve("target.json"),"private existing data");
        var alias=root.resolve("alias.json");
        try{Files.createSymbolicLink(alias,target);}catch(IOException|UnsupportedOperationException|SecurityException unavailable){
            org.junit.jupiter.api.Assumptions.assumeTrue(false,"Symbolic links unavailable");
        }
        assertThrows(IOException.class,()->PortableProfile.read(alias));
        assertThrows(IOException.class,()->new PortableProfile("Dev",ProfilePreferences.EMPTY).writeNew(alias));
        assertEquals("private existing data",Files.readString(target));
    }
}