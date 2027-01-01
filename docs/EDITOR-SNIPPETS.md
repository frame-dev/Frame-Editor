# Local snippets, indentation and shortcuts

Edit **Settings → Completion & Syntax → Completion vocabulary** or the shared `completions.yml`. Existing scalar snippets still use the first unescaped `|` as their caret marker; `\|` inserts a literal pipe, and later pipes remain literal.

A structured snippet can use ordered tab stops and the current editor indentation:

```yaml
yaml:
  snippets:
    service:
      body: |-
        $1:
            enabled: ${2:true}
            $0
      format: placeholders
      indent: relative
```

Type the trigger and choose its completion (Ctrl+Space by default). `$1` or `${1:default}` is the first editable stop, Tab advances, Shift+Tab goes back, and `$0` is the final caret. Escape, clicking outside the active placeholder or leaving the editor restores the usual shortcuts. This is simple ordered navigation, not mirrored variables, nested TextMate expressions, or choices. Use unique stop numbers for distinct fields.

Structured fields:

- `body`: insertion text.
- `format`: `legacy` (default), `placeholders` (numeric stops), or `literal` (no special marker interpretation).
- `indent`: `preserve` (default; existing template whitespace preserved), or `relative` (each four leading template spaces or tab after a newline becomes one current editor indentation unit; any leftover spaces remain). The editor's existing line indentation is also preserved. YAML uses spaces; XML, Java and other languages respect their configured mode.

In the editor's indentation status menu you can now select wider space indentation up to the existing settings limits (YAML 1–9, other languages 1–16), and a tab width without switching back to spaces. Changing these values affects the corresponding language defaults and open tabs rather than transforming file contents.

Shortcuts remain configurable in Settings and in opt-in profiles. Upgrading an uncustomized standard workbench adds the new editor commands and only assigns available defaults, never replacing an explicit shortcut or taking its occupied key combination. Existing customized layouts retain their arrangement; missing Help actions are restored so update information remains accessible.
