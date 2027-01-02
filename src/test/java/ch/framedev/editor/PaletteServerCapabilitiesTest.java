package ch.framedev.editor;

import org.eclipse.lsp4j.ServerCapabilities;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static ch.framedev.editor.LanguageServers.SemanticOperation.*;

class PaletteServerCapabilitiesTest {
    @Test void doesNotInventSemanticOperationsFromAConnectedServer(){
        var capabilities=new ServerCapabilities();
        assertTrue(LanguageServers.advertisedOperations(capabilities).isEmpty());
        capabilities.setDefinitionProvider(true);
        capabilities.setReferencesProvider(false);
        capabilities.setRenameProvider(new org.eclipse.lsp4j.RenameOptions());
        capabilities.setCodeActionProvider(true);
        capabilities.setCompletionProvider(new org.eclipse.lsp4j.CompletionOptions());
        capabilities.setDocumentSymbolProvider(true);
        capabilities.setWorkspaceSymbolProvider(false);
        capabilities.setDocumentFormattingProvider(true);
        assertEquals(Set.of(DEFINITION,RENAME,CODE_ACTION,COMPLETION,DOCUMENT_SYMBOLS,FORMATTING),LanguageServers.advertisedOperations(capabilities));
    }
}
