package ch.framedev.assistant;

import org.junit.jupiter.api.Test;
import javax.swing.*;
import javax.swing.text.*;
import static org.junit.jupiter.api.Assertions.*;

class AssistantTranscriptTest {
    @Test void streamingMarkdownRoleAndDiffAreStyledWithoutHtmlOrExternalResources() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var chat=new AssistantTranscript("Codex");
            chat.begin("literal **user**");
            chat.appendAnswer("## Answer\n\n**Bold** and `code`.\n\n- first\n- second\n\n```diff\n-old\n");
            chat.flush();
            chat.appendAnswer("+new\n```\n\n![tracking](https://example.invalid/image) [click](javascript:alert(1)) <img src=x>\n");
            chat.flush();
            String text=chat.getText().replace("\r\n","\n");
            assertTrue(text.contains("You\nliteral **user**"),text);
            assertTrue(text.contains("Codex\nAnswer"),text);
            assertTrue(text.contains("Bold and code."),text);
            assertTrue(text.contains("•  first"),text);
            assertTrue(text.contains("diff\n-old\n+new"),text);
            assertTrue(text.contains("[Image omitted: tracking]"),text);
            assertTrue(text.contains("<img src=x>"),text);
            assertFalse(text.contains("```"));assertFalse(text.contains("https://example.invalid/image"));
            assertFalse(text.contains("javascript:"));
            assertFalse(chat.isEditable());assertFalse(chat.getEditorKit() instanceof javax.swing.text.html.HTMLEditorKit);
            StyledDocument doc=chat.getStyledDocument();
            assertTrue(StyleConstants.isBold(doc.getCharacterElement(text.indexOf("Bold")).getAttributes()));
            assertEquals(java.awt.Font.MONOSPACED,StyleConstants.getFontFamily(doc.getCharacterElement(text.indexOf("-old")).getAttributes()));
            assertNotEquals(StyleConstants.getForeground(doc.getCharacterElement(text.indexOf("-old")).getAttributes()),
                    StyleConstants.getForeground(doc.getCharacterElement(text.indexOf("+new")).getAttributes()));
            chat.note("Review pending");chat.flush();assertTrue(chat.getText().replace("\r\n","\n").contains("Status\nReview pending"));
            chat.begin("second prompt");chat.appendAnswer("second answer");chat.flush();assertTrue(chat.getText().replace("\r\n","\n").contains("Review pending"));assertTrue(chat.getText().replace("\r\n","\n").endsWith("second answer\n\n"));
            chat.clearConversation();assertTrue(chat.getText().replace("\r\n","\n").isEmpty());
        });
    }

    @Test void streamedGfmTableIsAlignedStyledAndSelectableWithSafeInlineContent() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            try {
                var chat=new AssistantTranscript("Codex");chat.setSize(760,480);
                chat.begin("Show table");
                chat.appendAnswer("## Results\n\n| Name | Count | Notes |\n| :--- | ---: | :---: |\n");
                chat.flush();
                chat.appendAnswer("| **Core** | 32 | <img src=unsafe> |\n| A\\|B | 7 | [file](https://example.invalid) |\n\nAfter table\n");
                chat.flush();
                var doc=chat.getStyledDocument();String text=doc.getText(0,doc.getLength());
                assertTrue(text.contains("\tName\tCount\tNotes"),text);
                assertTrue(text.contains("\tCore\t32\t<img src=unsafe>"),text);
                assertTrue(text.contains("\tA|B\t7\tfile"),text);
                assertFalse(text.contains("---:"));assertFalse(text.contains("https://example.invalid"));
                int header=text.indexOf("Name"),core=text.indexOf("Core"),after=text.indexOf("After table");
                assertTrue(StyleConstants.isBold(doc.getCharacterElement(header).getAttributes()));
                assertTrue(StyleConstants.isBold(doc.getCharacterElement(core).getAttributes()));
                var tabs=StyleConstants.getTabSet(doc.getParagraphElement(core).getAttributes());
                assertNotNull(tabs);assertEquals(3,tabs.getTabCount());
                assertEquals(TabStop.ALIGN_RIGHT,tabs.getTab(1).getAlignment());
                assertEquals(TabStop.ALIGN_CENTER,tabs.getTab(2).getAlignment());
                chat.getUI().getRootView(chat).setSize(760-chat.getInsets().left-chat.getInsets().right,480);
                var image=new java.awt.image.BufferedImage(760,480,java.awt.image.BufferedImage.TYPE_INT_RGB);
                var graphics=image.createGraphics();
                try{chat.paint(graphics);}finally{graphics.dispose();}
                // Swing's initial model-to-view mapping for streamed tabs is lazy;
                // measure the layout actually painted to the user.
                assertEquals(chat.modelToView2D(header).getX(),chat.modelToView2D(core).getX(),1.0);
                assertNull(StyleConstants.getTabSet(doc.getParagraphElement(after).getAttributes()));
                chat.select(core,core+4);assertEquals("Core",chat.getSelectedText());
                chat.setTextFontSize(18f);
                assertTrue(chat.getText().contains("Core"));assertEquals("Core",chat.getSelectedText());
            }catch(BadLocationException ex){throw new AssertionError(ex);}
        });
    }

    @Test void narrowDockUsesLabelledRowsInsteadOfClippingOrMixingColumns() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var chat=new AssistantTranscript("Codex");chat.setSize(250,400);
            chat.begin("Show table");
            chat.appendAnswer("| Component | Status |\n| --- | --- |\n| Even a very long name | A lengthy description that cannot fit in the dock without wrapping |\n| Next | Done |\n");
            chat.flush();
            String text=chat.getText().replace("\r\n","\n");
            assertTrue(text.contains("Component: Even a very long name\nStatus: A lengthy description"),text);
            assertTrue(text.contains("Component: Next\nStatus: Done"),text);
            assertFalse(text.contains("| ---"));
        });
    }

    @Test void actionOutputIsCollapsedLiteralBoundedGroupedAndSeparateFromAnswer() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var chat=new AssistantTranscript("Codex");chat.setSize(440,600);
            chat.begin("Run fixture");chat.flush();
            chat.appendActivity("first","Running command","mvn test");
            chat.appendActivity("second","Running command","git status");
            chat.appendActivity("first","Command output","**literal");
            chat.appendActivity("second","Command output","git details\n");
            chat.appendActivity("first","Command output","**\n<img src=x>\n");
            chat.appendActivity("first","Command finished","completed · exit 0");
            chat.appendActivity("second","Command finished","completed · exit 0");
            chat.appendAnswer("**Done**");chat.flush();
            String text=chat.getText().replace("\r\n","\n");
            assertTrue(text.contains("Build / test"),text);assertTrue(text.contains("mvn test"),text);assertTrue(text.contains("exit 0"),text);
            assertTrue(text.contains("Git command"),text);assertTrue(text.contains("git status"),text);
            assertFalse(text.contains("**literal**"));assertFalse(text.contains("git details"));
            assertTrue(text.endsWith("Codex\nDone\n\n"),text);
            assertFalse(text.contains("Codex\n\n"));

            assertTrue(chat.toggleActivityAt(text.indexOf("mvn test")));
            text=chat.getText().replace("\r\n","\n");
            assertTrue(text.contains("mvn test\n**literal**\n<img src=x>\n"),text);
            assertFalse(text.contains("git details"));
            var doc=chat.getStyledDocument();
            assertEquals(java.awt.Font.MONOSPACED,StyleConstants.getFontFamily(doc.getCharacterElement(text.indexOf("**literal**")).getAttributes()));
            assertFalse(StyleConstants.isBold(doc.getCharacterElement(text.indexOf("**literal**")).getAttributes()));
            // No character background is set: StyleConstants.getBackground
            // returns a platform default (black on macOS) for this unset
            // attribute. The code card's actual background is painted by its
            // paragraph view, not a label background.
            assertCodeCardContrast(chat,text.indexOf("**literal**"));
            int literal=text.indexOf("**literal**");chat.select(literal,literal+11);
            assertEquals("**literal**",chat.getSelectedText());
            chat.setCaretPosition(text.indexOf("mvn test"));
            chat.getActionMap().get("frame.toggleActivity").actionPerformed(new java.awt.event.ActionEvent(chat,0,"collapse"));
            text=chat.getText().replace("\r\n","\n");
            assertFalse(text.contains("**literal**"));
            assertTrue(chat.toggleActivityAt(text.indexOf("git status")));
            assertTrue(chat.getText().contains("git details"));

            chat.appendActivity("huge","Large output","a".repeat(90_000));
            chat.appendActivity("huge","Large output","END-OF-OUTPUT");chat.flush();
            assertFalse(chat.getText().contains("END-OF-OUTPUT"));
            assertTrue(chat.toggleActivityAt(chat.getText().replace("\r\n","\n").indexOf("Large output")));
            assertTrue(chat.getText().length()<81_000);
            assertTrue(chat.getText().contains("END-OF-OUTPUT"));
        });
    }

    private static void assertCodeCardContrast(AssistantTranscript chat,int offset){
        try{
            var attrs=chat.getStyledDocument().getCharacterElement(offset).getAttributes();
            assertFalse(attrs.isDefined(StyleConstants.Background),"Code should not be covered by character-span backgrounds");
            assertEquals(Boolean.TRUE,chat.getStyledDocument().getParagraphElement(offset).getAttributes()
                    .getAttribute(ch.framedev.ui.RichCodeBlock.BLOCK));
            chat.getUI().getRootView(chat).setSize(chat.getWidth()-chat.getInsets().left-chat.getInsets().right,chat.getHeight());
            var image=new java.awt.image.BufferedImage(chat.getWidth(),chat.getHeight(),java.awt.image.BufferedImage.TYPE_INT_RGB);
            var graphics=image.createGraphics();try{chat.paint(graphics);}finally{graphics.dispose();}
            var line=chat.modelToView2D(offset);
            int x=chat.getWidth()-chat.getInsets().right-8,y=(int)line.getCenterY();
            var painted=new java.awt.Color(image.getRGB(x,y));
            assertEquals(ch.framedev.ui.RichCodeBlock.background(chat),painted,"Native code card paints a full-width theme background");
            double foreground=luminance(StyleConstants.getForeground(attrs)),background=luminance(painted);
            assertTrue((Math.max(foreground,background)+.05)/(Math.min(foreground,background)+.05)>=4.5,
                    "Literal output needs readable contrast against rendered card");
        }catch(BadLocationException ex){throw new AssertionError(ex);}
    }
    private static double luminance(java.awt.Color color){
        return .2126*linear(color.getRed())+.7152*linear(color.getGreen())+.0722*linear(color.getBlue());
    }
    private static double linear(int channel){
        double value=channel/255.0;return value<=.04045?value/12.92:Math.pow((value+.055)/1.055,2.4);
    }
    @Test void expandedCodeCardContrastUsesActualPaintInLightAndDarkThemes() throws Exception{
        SwingUtilities.invokeAndWait(()->{
            for(boolean dark:new boolean[]{false,true}){
                var chat=new AssistantTranscript("Codex");chat.setSize(380,420);
                chat.setForeground(dark?new java.awt.Color(223,221,239):new java.awt.Color(39,39,45));
                chat.setBackground(dark?new java.awt.Color(31,30,54):new java.awt.Color(248,248,250));
                chat.begin("Run");chat.appendActivity("command","Running command","mvn test");
                chat.appendActivity("command","Command output","sample log line");chat.flush();
                assertTrue(chat.toggleActivityAt(chat.getText().replace("\r\n","\n").indexOf("mvn test")));
                assertCodeCardContrast(chat,chat.getText().replace("\r\n","\n").indexOf("sample log line"));
            }
        });
    }
    @Test void wrappedCodeAndLongActivityKeepWholeConversationWithinNarrowViewport() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            try{
                var chat=new AssistantTranscript("Codex");
                var scroll=new JScrollPane(chat);
                scroll.setSize(350,380);scroll.doLayout();
                String longPath="a".repeat(300);
                chat.begin("Inspect this synthetic fixture");
                chat.appendActivity("long","Running command","shell -Command "+longPath);
                chat.appendActivity("long","Command output",longPath+"\n");
                chat.appendActivity("long","Command finished","exit 0");
                chat.appendAnswer("A code sample.\n\n"+new String(new char[]{96,96,96})+"java\nString value = \""+longPath+"\";\n"
                        +new String(new char[]{96,96,96})+"\n\nAfter block");
                chat.flush();scroll.doLayout();scroll.getViewport().doLayout();
                assertTrue(chat.getScrollableTracksViewportWidth());
                assertTrue(chat.toggleActivityAt(chat.getText().indexOf("aaa")));
                assertFalse(chat.getText().contains("String value"),"Long fenced code starts collapsed");
                assertTrue(chat.toggleActivityAt(chat.getText().indexOf("java")));
                scroll.doLayout();scroll.getViewport().doLayout();
                var image=new java.awt.image.BufferedImage(350,380,java.awt.image.BufferedImage.TYPE_INT_RGB);
                var graphics=image.createGraphics();try{scroll.paint(graphics);}finally{graphics.dispose();}
                assertFalse(scroll.getHorizontalScrollBar().isVisible(),"Whole transcript must wrap instead of horizontally scrolling");
                String text=chat.getText().replace("\r\n","\n");
                int start=text.indexOf("String value"),last=start+"String value = \"".length()+longPath.length()-1;
                assertTrue(start>=0);
                var first=chat.modelToView2D(start);var end=chat.modelToView2D(last);
                assertNotNull(first);assertNotNull(end);
                assertTrue(end.getY()>first.getY(),"Long fenced code line must wrap");
                assertTrue(end.getX()<=scroll.getViewport().getExtentSize().width,"Wrapped code inside viewport");
                chat.select(start,last+1);
                assertTrue(chat.getSelectedText().endsWith(longPath));
                chat.setCaretPosition(text.indexOf("java"));
                chat.getActionMap().get("frame.toggleActivity").actionPerformed(new java.awt.event.ActionEvent(chat,0,"collapse code"));
                assertFalse(chat.getText().contains("String value"));
                chat.appendAnswer("\n\nMore prose");chat.flush();
                assertFalse(chat.getText().contains("String value"),"Explicit collapsed state persists on streamed rerender");
            }catch(BadLocationException ex){throw new AssertionError(ex);}
        });
    }

    @Test void wheelWithZoomListenerAndStreamingPreserveReadingPositionAndFollowBottom() throws Exception {
        var chatRef=new java.util.concurrent.atomic.AtomicReference<AssistantTranscript>();
        var scrollRef=new java.util.concurrent.atomic.AtomicReference<JScrollPane>();
        SwingUtilities.invokeAndWait(()->{
            var chat=new AssistantTranscript("Codex");var scroll=new JScrollPane(chat);
            chatRef.set(chat);scrollRef.set(scroll);
            // The Codex panel listens to CTRL+wheel to zoom; normal wheel must
            // still reach the enclosing scrollpane rather than disappearing.
            chat.addMouseWheelListener(event->{if(event.isControlDown())event.consume();});
            scroll.setSize(330,230);scroll.doLayout();
            chat.begin("Long fixture");chat.appendAnswer(("Paragraph of sample prose.\n\n").repeat(65));chat.flush();
            scroll.doLayout();scroll.getViewport().doLayout();
        });
        SwingUtilities.invokeAndWait(()->{
            var chat=chatRef.get();var scroll=scrollRef.get();
            scroll.doLayout();scroll.getViewport().doLayout();
            var bar=scroll.getVerticalScrollBar();
            assertTrue(bar.getMaximum()-bar.getVisibleAmount()>200,"Fixture must be scrollable");
            bar.setValue(0);
            chat.dispatchEvent(new java.awt.event.MouseWheelEvent(chat,java.awt.event.MouseEvent.MOUSE_WHEEL,
                    System.currentTimeMillis(),0,50,50,0,false,
                    java.awt.event.MouseWheelEvent.WHEEL_UNIT_SCROLL,3,4));
            assertTrue(bar.getValue()>0,"Regular wheel scrolls despite CTRL-zoom child listener");
            int afterWheel=bar.getValue();
            chat.dispatchEvent(new java.awt.event.MouseWheelEvent(chat,java.awt.event.MouseEvent.MOUSE_WHEEL,
                    System.currentTimeMillis(),java.awt.event.InputEvent.CTRL_DOWN_MASK,50,50,0,false,
                    java.awt.event.MouseWheelEvent.WHEEL_UNIT_SCROLL,3,4));
            assertEquals(afterWheel,bar.getValue(),"CTRL wheel consumed by zoom does not scroll");
            bar.setValue(40);
            int start=chat.getText().replace("\r\n","\n").indexOf("Paragraph");
            chat.select(start,start+9);
            // Selecting may scroll the caret, so deliberately return to the reading position.
            bar.setValue(40);
            chat.appendAnswer("\n\nLater output.");chat.flush();
            scroll.doLayout();scroll.getViewport().doLayout();
        });
        SwingUtilities.invokeAndWait(()->{
            var chat=chatRef.get();var scroll=scrollRef.get();
            assertEquals(40,scroll.getVerticalScrollBar().getValue(),"Streaming while reading preserves the viewport");
            assertEquals("Paragraph",chat.getSelectedText());
            chat.setCaretPosition(chat.getDocument().getLength());
            var bar=scroll.getVerticalScrollBar();bar.setValue(bar.getMaximum());
            chat.appendAnswer(("\n\nMore sample text.").repeat(12));chat.flush();
            scroll.doLayout();scroll.getViewport().doLayout();
        });
        SwingUtilities.invokeAndWait(()->{
            var bar=scrollRef.get().getVerticalScrollBar();
            assertTrue(bar.getMaximum()-bar.getVisibleAmount()-bar.getValue()<=32,"New output follows reader at bottom");
        });
    }
    @Test void collapsedCommandCardsUseSingleVisualLinesAt320And440Pixels() throws Exception{
        SwingUtilities.invokeAndWait(()->{
            try{
                for(int width:new int[]{320,440}){
                    var chat=new AssistantTranscript("Codex");
                    chat.setFont(new java.awt.Font("Segoe UI",java.awt.Font.PLAIN,14));
                    var scroll=new JScrollPane(chat);
                    scroll.setSize(width,400);scroll.doLayout();scroll.getViewport().doLayout();
                    String command="mvn test -Dfixture="+("longArgument".repeat(35));
                    chat.begin("Run");
                    chat.appendActivity("mvn","Running command",command);
                    chat.appendActivity("mvn","Command output","literal output");
                    chat.appendActivity("mvn","Command finished","completed exit 0");
                    chat.flush();scroll.doLayout();scroll.getViewport().doLayout();
                    var image=new java.awt.image.BufferedImage(width,400,java.awt.image.BufferedImage.TYPE_INT_RGB);
                    var g=image.createGraphics();try{scroll.paint(g);}finally{g.dispose();}
                    String text=chat.getDocument().getText(0,chat.getDocument().getLength());
                    int start=text.indexOf("Build / test"), status=text.indexOf("exit 0"), preview=text.indexOf("mvn test"), newline=text.indexOf('\n',preview);
                    assertTrue(start>=0&&status>start&&preview>status&&newline>preview,text);
                    assertEquals(chat.modelToView2D(start).getY(),chat.modelToView2D(status).getY(),1.0);
                    assertEquals(chat.modelToView2D(preview).getY(),chat.modelToView2D(newline-1).getY(),1.0);
                    assertFalse(text.contains(command));assertFalse(text.contains("literal output"));
                    assertTrue(chat.toggleActivityAt(preview));
                    assertTrue(chat.getText().contains(command));assertTrue(chat.getText().contains("literal output"));
                    assertFalse(scroll.getHorizontalScrollBar().isVisible());
                }
            }catch(BadLocationException ex){throw new AssertionError(ex);}
        });
    }
    @Test void taskListsAndNestedItemsRetainSemanticsAndVisualIndent() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var chat=new AssistantTranscript("Codex");
            chat.begin("Show checklist");
            chat.appendAnswer("- [x] Verified **core**\n- [ ] Check extension\n  - nested item\n\n> Quote");
            chat.flush();
            String text=chat.getText().replace("\r\n","\n");
            assertTrue(text.contains("[x]  Verified core"),text);
            assertTrue(text.contains("[ ]  Check extension"),text);
            var doc=chat.getStyledDocument();
            assertTrue(StyleConstants.isBold(doc.getCharacterElement(text.indexOf("[x]")).getAttributes()));
            assertTrue(StyleConstants.getLeftIndent(doc.getParagraphElement(text.indexOf("nested item")).getAttributes()) >
                    StyleConstants.getLeftIndent(doc.getParagraphElement(text.indexOf("Check extension")).getAttributes()));
            assertTrue(StyleConstants.isItalic(doc.getCharacterElement(text.indexOf("Quote")).getAttributes()));
        });
    }}