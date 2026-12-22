# Syntax examples from Nostos

These files check that the plugin accepts and rejects the same syntax as Nostos does.

- `valid/` and `invalid/` are copies of `.nos` files from the [nostos repository](https://github.com/pegesund/nostos),
  mostly from `tests/`. `__` in a file name replaces `/` in the original path.
- `parser_tests.txt` holds the code snippets in `crates/syntax/tests/parser_tests.rs`. Expressions are wrapped in
  `main() = …`.
- `plugin_examples.txt` holds examples written for this plugin.

`valid` and `invalid` are the verdicts of `nostos_syntax::parse` at commit `40a49a1c`. Programs in `valid/` may still have
type errors or fail at run time.

Nostos is licensed under the MIT licence.
