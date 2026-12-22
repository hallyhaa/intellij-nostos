package org.babelserver.intellijnostos;

import com.intellij.lexer.FlexLexer;
import com.intellij.psi.tree.IElementType;
import static com.intellij.psi.TokenType.BAD_CHARACTER;
import static com.intellij.psi.TokenType.WHITE_SPACE;
import static org.babelserver.intellijnostos.psi.NostosTypes.*;

%%

%public
%class NostosFlexLexer
%implements FlexLexer
%unicode
%function advance
%type IElementType

%state S_BLOCK_COMMENT
%state S_STRING
%state S_SINGLE_STRING

%{
    public NostosFlexLexer() {
        this((java.io.Reader)null);
    }

    /**
     * The number of open braces in each open string interpolation (${...}),
     * the innermost last. A string in an interpolation may have its own.
     */
    private int[] braceDepths = new int[4];
    private int interpolations = 0;

    private void openInterpolation() {
        if (interpolations == braceDepths.length) {
            braceDepths = java.util.Arrays.copyOf(braceDepths, 2 * interpolations);
        }
        braceDepths[interpolations++] = 1;
    }

    private void openBrace() {
        if (interpolations > 0) braceDepths[interpolations - 1]++;
    }

    /** Returns true if the brace closes an interpolation. */
    private boolean closeBrace() {
        if (interpolations == 0 || --braceDepths[interpolations - 1] > 0) return false;
        interpolations--;
        return true;
    }

    /** The brace depths of the three innermost interpolations, five bits for each. */
    public int getInterpolationState() {
        int state = 0;
        for (int i = Math.max(0, interpolations - 3); i < interpolations; i++) {
            state = state << 5 | Math.min(braceDepths[i], 31);
        }
        return state;
    }

    public void setInterpolationState(int state) {
        interpolations = 0;
        for (int shift = 10; shift >= 0; shift -= 5) {
            int depth = state >> shift & 31;
            if (depth > 0) {
                openInterpolation();
                braceDepths[interpolations - 1] = depth;
            }
        }
    }

    /**
     * Ends a line comment before the brace that closes the interpolation around
     * it. Nostos finds that brace first, so braces in the comment count, except
     * in quotes.
     */
    private void limitComment() {
        if (interpolations == 0) return;
        char quote = 0;
        for (int i = 1; i < yylength(); i++) {
            char c = yycharat(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '{') {
                openBrace();
            } else if (c == '}') {
                if (braceDepths[interpolations - 1] == 1) {
                    yypushback(yylength() - i);
                    return;
                }
                closeBrace();
            }
        }
    }

    private IElementType identifierOrKeyword(boolean beforeParen) {
        String text = yytext().toString();
        switch (text) {
            case "if": return IF;
            case "then": return THEN;
            case "else": return ELSE;
            case "match": return MATCH;
            case "type": return TYPE_KW;
            case "trait": return TRAIT;
            case "end": return END;
            case "use": return USE;
            case "pub": return PUB;
            case "private": return PRIVATE;
            case "module": return MODULE_KW;
            case "import": return IMPORT;
            case "var": return VAR;
            case "mvar": return MVAR;
            case "const": return CONST;
            case "for": return FOR;
            case "to": return TO;
            case "while": return WHILE;
            case "do": return DO;
            case "break": return BREAK;
            case "continue": return CONTINUE;
            case "return": return RETURN;
            case "spawn": return SPAWN;
            case "spawn_link": return SPAWN_LINK;
            case "spawn_monitor": return SPAWN_MONITOR;
            case "receive": return RECEIVE;
            case "after": return AFTER;
            case "try": return TRY;
            case "catch": return CATCH;
            case "finally": return FINALLY;
            case "panic": return PANIC;
            case "when": return WHEN;
            case "not": return NOT;
            case "true": return TRUE;
            case "false": return FALSE;
            case "self": return SELF;
            case "Self": return SELF_TYPE;
            case "reactive": return REACTIVE;
            case "extern": return EXTERN;
            case "test": return TEST;
            case "quote": return QUOTE;
            case "from": return FROM;
            case "template": return TEMPLATE;
            case "_": return UNDERSCORE;
            default:
                if (Character.isUpperCase(text.charAt(0))) {
                    return TYPE_NAME;
                }
                return beforeParen ? FUNCTION_NAME : IDENTIFIER;
        }
    }
%}

// Character classes
LineTerminator  = \r|\n|\r\n
Spaces          = [ \t]
WhiteSpace      = {Spaces} | {LineTerminator}
Digit           = [0-9]
HexDigit        = [0-9a-fA-F]
BinDigit        = [01]
Letter          = [a-zA-Z]
IdentStart      = {Letter} | "_"
IdentPart       = {Letter} | {Digit} | "_"
Identifier      = {IdentStart} {IdentPart}*

// Numbers
DecInteger      = {Digit} ({Digit} | "_")*
HexInteger      = 0 [xX] ({HexDigit} | "_")+
BinInteger      = 0 [bB] ({BinDigit} | "_")+
FracPart        = "." {Digit} ({Digit} | "_")*
Exponent        = [eE] [+-]? {Digit}+
DecimalSuffix   = "d"
IntegerSuffix   = "i8" | "i16" | "i32" | "u8" | "u16" | "u32" | "u64" | "n"
TypedInteger    = {DecInteger} {IntegerSuffix}
FloatNumber     = {DecInteger} {FracPart} {Exponent}? "f32"?
                | {DecInteger} {FracPart}? {DecimalSuffix}

%%

/* ===== S_BLOCK_COMMENT state ===== */

<S_BLOCK_COMMENT> {
    "*#"            { yybegin(YYINITIAL); return BLOCK_COMMENT; }
    [^*]+           { return BLOCK_COMMENT; }
    "*"             { return BLOCK_COMMENT; }
    <<EOF>>         { yybegin(YYINITIAL); return BLOCK_COMMENT; }
}

/* ===== S_STRING state ===== */

<S_STRING> {
    "${"            { openInterpolation(); yybegin(YYINITIAL); return INTERPOLATION_START; }
    \"              { yybegin(YYINITIAL); return STRING; }
    \\[^\r\n]       { return STRING; }
    [^\"\\$\r\n]+   { return STRING; }
    "$"             { return STRING; }
    \\              { return STRING; }
    {LineTerminator} { return STRING; }
    <<EOF>>         { yybegin(YYINITIAL); return STRING; }
}

/* ===== S_SINGLE_STRING state (single-quoted strings, no interpolation) ===== */

<S_SINGLE_STRING> {
    \'              { yybegin(YYINITIAL); return STRING; }
    \\[^\r\n]       { return STRING; }
    [^\'\\\r\n]+    { return STRING; }
    {LineTerminator} { return STRING; }
    <<EOF>>         { yybegin(YYINITIAL); return STRING; }
}

/* ===== YYINITIAL state ===== */

<YYINITIAL> {
    // Whitespace
    {WhiteSpace}+                   { return WHITE_SPACE; }

    // Set literal start (must come before comment rules)
    "#{"                            { openBrace(); return HASH_LBRACE; }

    // Block comment start
    "#*"                            { yybegin(S_BLOCK_COMMENT); return BLOCK_COMMENT; }

    // Line comments (# followed by anything except * or {)
    "#" [^*{\r\n] [^\r\n]*         { limitComment(); return COMMENT; }
    "#"                             { return COMMENT; }

    // String start
    \"                              { yybegin(S_STRING); return STRING; }

    // Single-quoted string start
    \'                              { yybegin(S_SINGLE_STRING); return STRING; }

    // Numbers (specific before general)
    {HexInteger}                    { return NUMBER; }
    {BinInteger}                    { return NUMBER; }
    {FloatNumber}                   { return NUMBER; }
    {TypedInteger}                  { return NUMBER; }
    {DecInteger}                    { return NUMBER; }

    // Function names: identifier followed by ( with optional spaces
    {Identifier} / {Spaces}* "("   { return identifierOrKeyword(true); }

    // Identifiers and keywords
    {Identifier}                    { return identifierOrKeyword(false); }

    // Two-char operators (must come before single-char)
    "++"                            { return PLUS_PLUS; }
    "::"                            { return COLON_COLON; }
    "->"                            { return ARROW; }
    "<-"                            { return SEND_OP; }
    "<="                            { return LE; }
    ">="                            { return GE; }
    "=="                            { return EQ_EQ; }
    "!="                            { return BANG_EQ; }
    "&&"                            { return AMP_AMP; }
    "||"                            { return PIPE_PIPE; }
    "**"                            { return STAR_STAR; }
    "+="                            { return PLUS_EQ; }
    "=>"                            { return FAT_ARROW; }
    "|>"                            { return PIPE_GT; }
    "-="                            { return MINUS_EQ; }
    "*="                            { return STAR_EQ; }
    "/="                            { return SLASH_EQ; }
    "..="                           { return DOT_DOT_EQ; }
    ".."                            { return DOT_DOT; }
    "%{"                            { openBrace(); return PERCENT_LBRACE; }

    // Single-char operators
    "+"                             { return PLUS; }
    "-"                             { return MINUS; }
    "*"                             { return STAR; }
    "/"                             { return SLASH; }
    "%"                             { return PERCENT; }
    "="                             { return EQ; }
    "<"                             { return LT; }
    ">"                             { return GT; }
    "!"                             { return BANG; }
    "."                             { return DOT; }
    "|"                             { return PIPE; }
    ","                             { return COMMA; }
    ";"                             { return SEMICOLON; }
    ":"                             { return COLON; }
    "@"                             { return AT; }
    "~"                             { return TILDE; }
    "^"                             { return CARET; }
    "&"                             { return AMP; }
    "?"                             { return QUESTION; }
    "\\"                            { return BACKSLASH; }

    // Brackets
    "("                             { return LPAREN; }
    ")"                             { return RPAREN; }
    "["                             { return LBRACKET; }
    "]"                             { return RBRACKET; }
    "{"                             { openBrace(); return LBRACE; }
    "}"                             { if (!closeBrace()) return RBRACE;
                                      yybegin(S_STRING);
                                      return INTERPOLATION_END; }

    // Catch-all
    [^]                             { return BAD_CHARACTER; }
}
