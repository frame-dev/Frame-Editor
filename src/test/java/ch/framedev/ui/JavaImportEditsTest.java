package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JavaImportEditsTest{
    @Test void importOnlyLexicalGuardRejectsChangedMethodOrLiteral(){
        String before="package demo;\nimport java.util.Set;\nimport java.util.List;\nclass Main { String name = \"A B\"; List<String> list; }";
        String after="package demo;\n\nimport java.util.List;\n\nclass Main { String name = \"A B\"; List<String> list; }";
        assertTrue(JavaImportEdits.onlyImports(before,after));
        assertFalse(JavaImportEdits.onlyImports(before,after.replace("A B","AB")));
        assertFalse(JavaImportEdits.onlyImports(before,after.replace("list;","other;")));
        assertFalse(JavaImportEdits.onlyImports(before,after.replace("list;","list; import java.lang.String;")));
        assertFalse(JavaImportEdits.onlyImports(before,after.replace("import java.util.List;","import java.util.List")));
    }
}
