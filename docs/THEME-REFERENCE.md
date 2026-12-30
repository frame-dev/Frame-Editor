# Theme reference

Frame themes are YAML documents. They define a palette and component settings, rather than replacing native operating system dialogs. A theme is available both through the configuration folder and through a theme extension JAR.

## Complete commented template

Copy this into a file named `my-purple.yml`. Change the values gradually. All colors must be quoted six-digit RGB values.

```yaml
# Unique name in View > Themes.
name: My Purple Theme

# Choose either dark or light (the FlatLaf base UI).
base: dark

# Main visual surfaces.
colors:
  background: '#2D2B55' # Editor canvas and active tab
  foreground: '#F8F8F2' # Ordinary text
  sidebar: '#242246'    # Explorer, Problems, Outline, Debug and tool panes
  accent: '#B362FF'     # Focus, active tab, primary actions
  selection: '#51468D'  # Text and list selection, bracket matching
  caret: '#FAD000'      # Insertion caret

# Editor font, independent of normal UI fonts.
font:
  family: Monospaced
  size: 15              # Integer 8–72

# Syntax tokens across supported lexers.
syntax:
  keyword: '#FAD000'     # class, if, return, public, include
  string: '#A5FF90'      # strings, quoted values, characters
  comment: '#A599E9'     # comments and subdued secondary text
  number: '#FF628C'      # integer/float/hex literals
  function: '#FFEE80'    # methods and function names
  type: '#9EFFFF'        # types and class identifiers
  constant: '#FF9D00'    # constants, booleans, entities
  property: '#9EFFFF'    # variables, keys, properties and attributes
  annotation: '#FFB86C'  # annotations, preprocessor directives
  operator: '#FF9D00'    # +, -, = and similar operators
  punctuation: '#D9D1FF' # delimiters, separators, brackets
  tag: '#FF628C'         # HTML/XML markup tag names
  error: '#FF667D'       # malformed token or invalid literal

components:
  cornerRadius: 10        # Integer 0–60
  padding: 8              # Integer 0–40
```

## How to install and preview

1. Open Frame and choose **View > Show configuration folder**.
2. Open `themes` and save the example as a new .yml file.
3. Select **Reload configuration** or open the theme picker.
4. Choose your theme. Return to the project using **Back to Project**.
5. Inspect Java, PHP with mixed HTML, YAML, JSON and Markdown.
6. Open Structure, Problems, a terminal and the Debug panel.
7. Switch to another theme, then switch back. Detached panels should not retain white backgrounds.

If you want to package the theme, use `registerTheme` from [Extension Recipes](EXTENSION-RECIPES.md).

## Design guidance

Choose a background first, then a readable foreground. Prefer a small, coherent set of syntax colors: one color for keywords, one for strings, one for numbers, distinct comments and a clear error color. Reserve the brightest accent for primary controls and focus. Avoid putting yellow or low-contrast pale text against a bright surface. Theme colors should work for a whole session, not only one file.

The actual token classification depends on the language lexer. A token may be highlighted as a type or function heuristically when no semantic server is available. This is normal. The theme specifies colors, not language grammar. Mixed PHP/HTML uses the same themed canvas rather than the default pastel secondary-language background.

## Validation and limitations

- `base` must be `dark` or `light`.
- Color strings must be quoted #RRGGBB.
- Name must not conflict with a different imported theme.
- Font family is an available font name; Java may fall back if the font is missing.
- Font size, corner radius and padding must be valid integers.
- Native OS file chooser appearance is controlled by the operating system.
- A theme does not install a new language server or change program behavior.
- Older themes can receive missing syntax categories from a predefined base. New themes should include the full schema.

## Sharing a theme

Use a unique theme name and include a screenshot from a disposable source file. Publish the YAML or the standalone theme extension JAR, not the entire local Frame configuration directory. Remove paths, credentials and private project contents from screenshots. If your theme extension is disabled, the already imported theme remains available until the user removes it from configuration.

See the [complete API](EXTENSION-API.md) for the exact `registerTheme` method contract.

