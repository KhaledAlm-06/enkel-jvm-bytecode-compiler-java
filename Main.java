import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Enkel: A JVM Language Compiler Emitting Real .class Bytecode
 * Source tutorial: http://jakubdziworski.github.io/categories.html#Enkel-ref
 *
 * Implements from scratch in pure JDK 21:
 * 1. Lexer & Recursive-Descent Parser for the Enkel language:
 *      EnkelProgram {
 *        main(string[] args) { ... }
 *        add(int a, int b) -> int { return a + b }
 *        var x = 10
 *        print x
 *        if (x > 5) { ... } else { ... }
 *        for i from 1 to 5 { ... }
 *      }
 * 2. Semantic Scope & Local Variable Slot Allocator
 * 3. Pure-Java JVM .class Binary Bytecode Emitter (0xCAFEBABE, Constant Pool,
 *    Methods, Code attributes, exact jump patching, max_stack/max_locals)
 * 4. Custom in-memory ClassLoader executing compiled Enkel classes natively
 *    on the live JDK 21 JVM!
 */
public class Main {

    // ========================================================================
    // 1. Lexer
    // ========================================================================

    enum TokType {
        CLASS, VAR, PRINT, IF, ELSE, FOR, FROM, TO, RETURN, INT_TY, STRING_TY, VOID_TY,
        IDENT, INT_LIT, STR_LIT,
        LBRACE, RBRACE, LPAREN, RPAREN, LBRACK, RBRACK, COMMA, ARROW,
        ASSIGN, PLUS, MINUS, MUL, DIV, MOD, EQ, NEQ, LT, GT, LE, GE,
        EOF
    }

    record Token(TokType type, String text, int intVal) {}

    static List<Token> lex(String src) {
        List<Token> out = new ArrayList<>();
        int i = 0, n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (Character.isWhitespace(c)) { i++; continue; }
            if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                while (i < n && src.charAt(i) != '\n') i++;
                continue;
            }
            if (c == '{') { out.add(new Token(TokType.LBRACE, "{", 0)); i++; }
            else if (c == '}') { out.add(new Token(TokType.RBRACE, "}", 0)); i++; }
            else if (c == '(') { out.add(new Token(TokType.LPAREN, "(", 0)); i++; }
            else if (c == ')') { out.add(new Token(TokType.RPAREN, ")", 0)); i++; }
            else if (c == '[') { out.add(new Token(TokType.LBRACK, "[", 0)); i++; }
            else if (c == ']') { out.add(new Token(TokType.RBRACK, "]", 0)); i++; }
            else if (c == ',') { out.add(new Token(TokType.COMMA, ",", 0)); i++; }
            else if (c == '+') { out.add(new Token(TokType.PLUS, "+", 0)); i++; }
            else if (c == '*') { out.add(new Token(TokType.MUL, "*", 0)); i++; }
            else if (c == '/') { out.add(new Token(TokType.DIV, "/", 0)); i++; }
            else if (c == '%') { out.add(new Token(TokType.MOD, "%", 0)); i++; }
            else if (c == '-' && i + 1 < n && src.charAt(i + 1) == '>') {
                out.add(new Token(TokType.ARROW, "->", 0)); i += 2;
            } else if (c == '-') { out.add(new Token(TokType.MINUS, "-", 0)); i++; }
            else if (c == '=' && i + 1 < n && src.charAt(i + 1) == '=') {
                out.add(new Token(TokType.EQ, "==", 0)); i += 2;
            } else if (c == '=') { out.add(new Token(TokType.ASSIGN, "=", 0)); i++; }
            else if (c == '!' && i + 1 < n && src.charAt(i + 1) == '=') {
                out.add(new Token(TokType.NEQ, "!=", 0)); i += 2;
            } else if (c == '<' && i + 1 < n && src.charAt(i + 1) == '=') {
                out.add(new Token(TokType.LE, "<=", 0)); i += 2;
            } else if (c == '<') { out.add(new Token(TokType.LT, "<", 0)); i++; }
            else if (c == '>' && i + 1 < n && src.charAt(i + 1) == '=') {
                out.add(new Token(TokType.GE, ">=", 0)); i += 2;
            } else if (c == '>') { out.add(new Token(TokType.GT, ">", 0)); i++; }
            else if (c == '"') {
                int j = ++i;
                while (j < n && src.charAt(j) != '"') j++;
                String s = src.substring(i, j);
                out.add(new Token(TokType.STR_LIT, s, 0));
                i = j + 1;
            } else if (Character.isDigit(c)) {
                int j = i;
                while (j < n && Character.isDigit(src.charAt(j))) j++;
                out.add(new Token(TokType.INT_LIT, src.substring(i, j), Integer.parseInt(src.substring(i, j))));
                i = j;
            } else if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(src.charAt(j)) || src.charAt(j) == '_')) j++;
                String w = src.substring(i, j);
                TokType t = switch (w) {
                    case "class" -> TokType.CLASS;
                    case "var" -> TokType.VAR;
                    case "print" -> TokType.PRINT;
                    case "if" -> TokType.IF;
                    case "else" -> TokType.ELSE;
                    case "for" -> TokType.FOR;
                    case "from" -> TokType.FROM;
                    case "to" -> TokType.TO;
                    case "return" -> TokType.RETURN;
                    case "int" -> TokType.INT_TY;
                    case "string" -> TokType.STRING_TY;
                    case "void" -> TokType.VOID_TY;
                    default -> TokType.IDENT;
                };
                out.add(new Token(t, w, 0));
                i = j;
            } else {
                throw new RuntimeException("Unexpected char: " + c);
            }
        }
        out.add(new Token(TokType.EOF, "", 0));
        return out;
    }

    // ========================================================================
    // 2. Enkel AST & Parser
    // ========================================================================

    enum EnkelType { INT, STRING, STRING_ARRAY, VOID }

    sealed interface Expr {}
    record IntLitExpr(int val) implements Expr {}
    record StrLitExpr(String val) implements Expr {}
    record VarRefExpr(String name) implements Expr {}
    record BinOpExpr(String op, Expr left, Expr right) implements Expr {}
    record CallExpr(String fnName, List<Expr> args) implements Expr {}

    sealed interface Stmt {}
    record VarDeclStmt(String name, Expr init) implements Stmt {}
    record AssignStmt(String name, Expr value) implements Stmt {}
    record PrintStmt(Expr expr) implements Stmt {}
    record ReturnStmt(Expr expr) implements Stmt {}
    record IfStmt(Expr cond, List<Stmt> thenBody, List<Stmt> elseBody) implements Stmt {}
    record ForRangeStmt(String varName, Expr start, Expr end, List<Stmt> body) implements Stmt {}
    record ExprStmt(Expr expr) implements Stmt {}

    record Param(String name, EnkelType type) {}
    record FuncDecl(String name, List<Param> params, EnkelType returnType, List<Stmt> body) {}
    record ClassDecl(String name, List<FuncDecl> functions) {}

    static class Parser {
        private final List<Token> toks;
        private int pos = 0;

        Parser(List<Token> toks) { this.toks = toks; }
        Token peek() { return toks.get(pos); }
        Token next() { return toks.get(pos++); }
        boolean match(TokType t) { if (peek().type() == t) { pos++; return true; } return false; }
        Token expect(TokType t, String msg) {
            if (peek().type() == t) return next();
            throw new RuntimeException(msg + " (got " + peek().type() + " '" + peek().text() + "')");
        }

        ClassDecl parseClass() {
            String cname = "EnkelProgram";
            if (match(TokType.CLASS)) {
                cname = expect(TokType.IDENT, "Expect class name").text();
                expect(TokType.LBRACE, "Expect '{'");
                List<FuncDecl> fns = new ArrayList<>();
                while (peek().type() != TokType.RBRACE) fns.add(parseFunction());
                expect(TokType.RBRACE, "Expect '}'");
                return new ClassDecl(cname, fns);
            }
            List<FuncDecl> fns = new ArrayList<>();
            while (peek().type() != TokType.EOF) fns.add(parseFunction());
            return new ClassDecl(cname, fns);
        }

        EnkelType parseType() {
            if (match(TokType.INT_TY)) return EnkelType.INT;
            if (match(TokType.VOID_TY)) return EnkelType.VOID;
            if (match(TokType.STRING_TY)) {
                if (match(TokType.LBRACK)) {
                    expect(TokType.RBRACK, "Expect ']'");
                    return EnkelType.STRING_ARRAY;
                }
                return EnkelType.STRING;
            }
            throw new RuntimeException("Expected type, got " + peek().text());
        }

        FuncDecl parseFunction() {
            String name = expect(TokType.IDENT, "Expect function name").text();
            expect(TokType.LPAREN, "Expect '('");
            List<Param> params = new ArrayList<>();
            if (peek().type() != TokType.RPAREN) {
                do {
                    EnkelType ty = parseType();
                    String pname = expect(TokType.IDENT, "Expect parameter name").text();
                    params.add(new Param(pname, ty));
                } while (match(TokType.COMMA));
            }
            expect(TokType.RPAREN, "Expect ')'");
            EnkelType ret = EnkelType.VOID;
            if (match(TokType.ARROW)) ret = parseType();
            List<Stmt> body = parseBlock();
            return new FuncDecl(name, params, ret, body);
        }

        List<Stmt> parseBlock() {
            expect(TokType.LBRACE, "Expect '{'");
            List<Stmt> stmts = new ArrayList<>();
            while (peek().type() != TokType.RBRACE) stmts.add(parseStmt());
            expect(TokType.RBRACE, "Expect '}'");
            return stmts;
        }

        Stmt parseStmt() {
            if (match(TokType.VAR)) {
                String name = expect(TokType.IDENT, "Expect var name").text();
                expect(TokType.ASSIGN, "Expect '='");
                return new VarDeclStmt(name, parseExpr());
            }
            if (match(TokType.PRINT)) return new PrintStmt(parseExpr());
            if (match(TokType.RETURN)) {
                Expr e = (peek().type() == TokType.RBRACE) ? null : parseExpr();
                return new ReturnStmt(e);
            }
            if (match(TokType.IF)) {
                boolean parens = match(TokType.LPAREN);
                Expr cond = parseExpr();
                if (parens) expect(TokType.RPAREN, "Expect ')'");
                List<Stmt> tb = parseBlock();
                List<Stmt> eb = match(TokType.ELSE) ? parseBlock() : List.of();
                return new IfStmt(cond, tb, eb);
            }
            if (match(TokType.FOR)) {
                String v = expect(TokType.IDENT, "Expect loop var").text();
                expect(TokType.FROM, "Expect 'from'");
                Expr s = parseExpr();
                expect(TokType.TO, "Expect 'to'");
                Expr e = parseExpr();
                return new ForRangeStmt(v, s, e, parseBlock());
            }
            if (peek().type() == TokType.IDENT && toks.get(pos + 1).type() == TokType.ASSIGN) {
                String name = next().text();
                next();
                return new AssignStmt(name, parseExpr());
            }
            return new ExprStmt(parseExpr());
        }

        Expr parseExpr() { return parseCmp(); }
        Expr parseCmp() {
            Expr left = parseAdd();
            while (peek().type() == TokType.EQ || peek().type() == TokType.NEQ
                || peek().type() == TokType.LT || peek().type() == TokType.GT
                || peek().type() == TokType.LE || peek().type() == TokType.GE) {
                String op = next().text();
                left = new BinOpExpr(op, left, parseAdd());
            }
            return left;
        }
        Expr parseAdd() {
            Expr left = parseMul();
            while (peek().type() == TokType.PLUS || peek().type() == TokType.MINUS) {
                String op = next().text();
                left = new BinOpExpr(op, left, parseMul());
            }
            return left;
        }
        Expr parseMul() {
            Expr left = parsePrimary();
            while (peek().type() == TokType.MUL || peek().type() == TokType.DIV || peek().type() == TokType.MOD) {
                String op = next().text();
                left = new BinOpExpr(op, left, parsePrimary());
            }
            return left;
        }
        Expr parsePrimary() {
            Token t = next();
            return switch (t.type()) {
                case INT_LIT -> new IntLitExpr(t.intVal());
                case STR_LIT -> new StrLitExpr(t.text());
                case IDENT -> {
                    if (match(TokType.LPAREN)) {
                        List<Expr> args = new ArrayList<>();
                        if (peek().type() != TokType.RPAREN) {
                            do { args.add(parseExpr()); } while (match(TokType.COMMA));
                        }
                        expect(TokType.RPAREN, "Expect ')'");
                        yield new CallExpr(t.text(), args);
                    }
                    yield new VarRefExpr(t.text());
                }
                case LPAREN -> {
                    Expr e = parseExpr();
                    expect(TokType.RPAREN, "Expect ')'");
                    yield e;
                }
                default -> throw new RuntimeException("Unexpected token in expr: " + t.text());
            };
        }
    }

    // ========================================================================
    // 3. Pure-Java JVM .class Bytecode Emitter (ClassFile v49.0 / 0xCAFEBABE)
    // ========================================================================

    static class ConstantPool {
        final ByteArrayOutputStream raw = new ByteArrayOutputStream();
        final DataOutputStream out = new DataOutputStream(raw);
        int count = 1; // 1-based JVM CP indexing
        final Map<String, Integer> utf8Cache = new HashMap<>();
        final Map<String, Integer> classCache = new HashMap<>();
        final Map<String, Integer> natCache = new HashMap<>();
        final Map<String, Integer> methodRefCache = new HashMap<>();
        final Map<String, Integer> fieldRefCache = new HashMap<>();

        int utf8(String s) throws IOException {
            if (utf8Cache.containsKey(s)) return utf8Cache.get(s);
            byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
            out.writeByte(1); // CONSTANT_Utf8
            out.writeShort(bytes.length);
            out.write(bytes);
            int idx = count++;
            utf8Cache.put(s, idx);
            return idx;
        }

        int clazz(String internalName) throws IOException {
            if (classCache.containsKey(internalName)) return classCache.get(internalName);
            int nameIdx = utf8(internalName);
            out.writeByte(7); // CONSTANT_Class
            out.writeShort(nameIdx);
            int idx = count++;
            classCache.put(internalName, idx);
            return idx;
        }

        int stringConst(String val) throws IOException {
            int utfIdx = utf8(val);
            out.writeByte(8); // CONSTANT_String
            out.writeShort(utfIdx);
            return count++;
        }

        int intConst(int val) throws IOException {
            out.writeByte(3); // CONSTANT_Integer
            out.writeInt(val);
            return count++;
        }

        int nameAndType(String name, String desc) throws IOException {
            String key = name + ":" + desc;
            if (natCache.containsKey(key)) return natCache.get(key);
            int nIdx = utf8(name);
            int dIdx = utf8(desc);
            out.writeByte(12); // CONSTANT_NameAndType
            out.writeShort(nIdx);
            out.writeShort(dIdx);
            int idx = count++;
            natCache.put(key, idx);
            return idx;
        }

        int fieldRef(String owner, String name, String desc) throws IOException {
            String key = owner + "." + name + ":" + desc;
            if (fieldRefCache.containsKey(key)) return fieldRefCache.get(key);
            int cIdx = clazz(owner);
            int natIdx = nameAndType(name, desc);
            out.writeByte(9); // CONSTANT_Fieldref
            out.writeShort(cIdx);
            out.writeShort(natIdx);
            int idx = count++;
            fieldRefCache.put(key, idx);
            return idx;
        }

        int methodRef(String owner, String name, String desc) throws IOException {
            String key = owner + "." + name + ":" + desc;
            if (methodRefCache.containsKey(key)) return methodRefCache.get(key);
            int cIdx = clazz(owner);
            int natIdx = nameAndType(name, desc);
            out.writeByte(10); // CONSTANT_Methodref
            out.writeShort(cIdx);
            out.writeShort(natIdx);
            int idx = count++;
            methodRefCache.put(key, idx);
            return idx;
        }
    }

    static class CodeBuilder {
        final ByteArrayOutputStream code = new ByteArrayOutputStream();
        final List<String> disasm = new ArrayList<>();

        int pos() { return code.size(); }
        void op(int opcode, String mnemonic) { code.write(opcode); disasm.add(mnemonic); }
        void opByte(int opcode, int arg, String mnemonic) {
            code.write(opcode); code.write(arg & 0xFF); disasm.add(mnemonic + " " + arg);
        }
        void opShort(int opcode, int arg, String mnemonic) {
            code.write(opcode);
            code.write((arg >> 8) & 0xFF);
            code.write(arg & 0xFF);
            disasm.add(mnemonic + " #" + arg);
        }

        int emitJumpPlaceholder(int opcode, String mnemonic) {
            int offsetPos = code.size();
            code.write(opcode);
            code.write(0);
            code.write(0);
            disasm.add(mnemonic + " -> ?");
            return offsetPos;
        }

        void patchJump(int instrPos, int targetPos) {
            int rel = targetPos - instrPos;
            byte[] arr = code.toByteArray();
            arr[instrPos + 1] = (byte) ((rel >> 8) & 0xFF);
            arr[instrPos + 2] = (byte) (rel & 0xFF);
            code.reset();
            code.write(arr, 0, arr.length);
        }
    }

    static class EnkelBytecodeCompiler {
        private final ConstantPool cp = new ConstantPool();
        private final Map<String, FuncDecl> fnMap = new HashMap<>();
        private String className;
        final List<String> disassemblyLog = new ArrayList<>();

        byte[] compile(ClassDecl cls) throws IOException {
            this.className = cls.name();
            for (FuncDecl f : cls.functions()) fnMap.put(f.name(), f);

            int thisClassIdx = cp.clazz(className);
            int superClassIdx = cp.clazz("java/lang/Object");
            int codeAttrNameIdx = cp.utf8("Code");

            // Emit methods into temporary buffers first so CP is finalized before writing header
            List<byte[]> compiledMethods = new ArrayList<>();

            // Default constructor <init>()V
            compiledMethods.add(compileDefaultConstructor(codeAttrNameIdx));
            for (FuncDecl fn : cls.functions()) {
                compiledMethods.add(compileFunction(fn, codeAttrNameIdx));
            }

            ByteArrayOutputStream fileOut = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(fileOut);
            dos.writeInt(0xCAFEBABE);
            dos.writeShort(0);   // minor version
            dos.writeShort(49);  // major version 49 (Java 5: classic type-inference verifier)
            dos.writeShort(cp.count);
            dos.write(cp.raw.toByteArray());
            dos.writeShort(0x0021); // ACC_PUBLIC | ACC_SUPER
            dos.writeShort(thisClassIdx);
            dos.writeShort(superClassIdx);
            dos.writeShort(0); // interfaces_count
            dos.writeShort(0); // fields_count
            dos.writeShort(compiledMethods.size());
            for (byte[] mBytes : compiledMethods) dos.write(mBytes);
            dos.writeShort(0); // class attributes_count
            return fileOut.toByteArray();
        }

        private byte[] compileDefaultConstructor(int codeAttrNameIdx) throws IOException {
            int nameIdx = cp.utf8("<init>");
            int descIdx = cp.utf8("()V");
            int objInit = cp.methodRef("java/lang/Object", "<init>", "()V");
            CodeBuilder cb = new CodeBuilder();
            cb.op(0x2A, "aload_0");
            cb.opShort(0xB7, objInit, "invokespecial Object.<init>");
            cb.op(0xB1, "return");
            return buildMethodBytes(0x0001, nameIdx, descIdx, codeAttrNameIdx, 1, 1, cb);
        }

        private String descriptorFor(FuncDecl fn) {
            StringBuilder sb = new StringBuilder("(");
            for (Param p : fn.params()) {
                sb.append(switch (p.type()) {
                    case INT -> "I";
                    case STRING -> "Ljava/lang/String;";
                    case STRING_ARRAY -> "[Ljava/lang/String;";
                    case VOID -> "V";
                });
            }
            sb.append(")");
            sb.append(switch (fn.returnType()) {
                case INT -> "I";
                case STRING -> "Ljava/lang/String;";
                case STRING_ARRAY -> "[Ljava/lang/String;";
                case VOID -> "V";
            });
            return sb.toString();
        }

        private byte[] compileFunction(FuncDecl fn, int codeAttrNameIdx) throws IOException {
            int nameIdx = cp.utf8(fn.name());
            String desc = descriptorFor(fn);
            int descIdx = cp.utf8(desc);

            Map<String, Integer> locals = new HashMap<>();
            Map<String, EnkelType> localTypes = new HashMap<>();
            int nextSlot = 0;
            for (Param p : fn.params()) {
                locals.put(p.name(), nextSlot++);
                localTypes.put(p.name(), p.type());
            }

            CodeBuilder cb = new CodeBuilder();
            int[] maxSlot = {nextSlot};
            for (Stmt s : fn.body()) {
                emitStmt(s, cb, locals, localTypes, maxSlot);
            }
            if (fn.returnType() == EnkelType.VOID) {
                cb.op(0xB1, "return");
            }

            disassemblyLog.add("Method " + fn.name() + desc + ": " + String.join("; ", cb.disasm));
            return buildMethodBytes(0x0009, nameIdx, descIdx, codeAttrNameIdx, 16, maxSlot[0] + 2, cb);
        }

        private void emitStmt(
                Stmt stmt,
                CodeBuilder cb,
                Map<String, Integer> locals,
                Map<String, EnkelType> localTypes,
                int[] maxSlot
        ) throws IOException {
            if (stmt instanceof VarDeclStmt v) {
                EnkelType ty = emitExpr(v.init(), cb, locals, localTypes);
                int slot = locals.computeIfAbsent(v.name(), k -> maxSlot[0]++);
                localTypes.put(v.name(), ty);
                if (ty == EnkelType.STRING) cb.opByte(0x3A, slot, "astore");
                else cb.opByte(0x36, slot, "istore");
            } else if (stmt instanceof AssignStmt a) {
                EnkelType ty = emitExpr(a.value(), cb, locals, localTypes);
                int slot = locals.get(a.name());
                if (ty == EnkelType.STRING) cb.opByte(0x3A, slot, "astore");
                else cb.opByte(0x36, slot, "istore");
            } else if (stmt instanceof PrintStmt p) {
                int sysOut = cp.fieldRef("java/lang/System", "out", "Ljava/io/PrintStream;");
                cb.opShort(0xB2, sysOut, "getstatic System.out");
                EnkelType ty = emitExpr(p.expr(), cb, locals, localTypes);
                String pDesc = (ty == EnkelType.STRING) ? "(Ljava/lang/String;)V" : "(I)V";
                int printlnRef = cp.methodRef("java/io/PrintStream", "println", pDesc);
                cb.opShort(0xB6, printlnRef, "invokevirtual println" + pDesc);
            } else if (stmt instanceof ReturnStmt r) {
                if (r.expr() == null) cb.op(0xB1, "return");
                else {
                    EnkelType ty = emitExpr(r.expr(), cb, locals, localTypes);
                    cb.op(ty == EnkelType.STRING ? 0xB0 : 0xAC, ty == EnkelType.STRING ? "areturn" : "ireturn");
                }
            } else if (stmt instanceof IfStmt ifs) {
                emitExpr(ifs.cond(), cb, locals, localTypes);
                int jmpFalse = cb.emitJumpPlaceholder(0x99, "ifeq"); // jump to else if 0
                for (Stmt s : ifs.thenBody()) emitStmt(s, cb, locals, localTypes, maxSlot);
                if (ifs.elseBody().isEmpty()) {
                    cb.patchJump(jmpFalse, cb.pos());
                } else {
                    int jmpEnd = cb.emitJumpPlaceholder(0xA7, "goto");
                    cb.patchJump(jmpFalse, cb.pos());
                    for (Stmt s : ifs.elseBody()) emitStmt(s, cb, locals, localTypes, maxSlot);
                    cb.patchJump(jmpEnd, cb.pos());
                }
            } else if (stmt instanceof ForRangeStmt fr) {
                emitExpr(fr.start(), cb, locals, localTypes);
                int slot = locals.computeIfAbsent(fr.varName(), k -> maxSlot[0]++);
                localTypes.put(fr.varName(), EnkelType.INT);
                cb.opByte(0x36, slot, "istore");

                int loopStart = cb.pos();
                cb.opByte(0x15, slot, "iload");
                emitExpr(fr.end(), cb, locals, localTypes);
                int jmpDone = cb.emitJumpPlaceholder(0xA3, "if_icmpgt"); // exit when i > end

                for (Stmt s : fr.body()) emitStmt(s, cb, locals, localTypes, maxSlot);

                // i++ via iinc slot 1
                cb.code.write(0x84);
                cb.code.write(slot & 0xFF);
                cb.code.write(1);
                cb.disasm.add("iinc " + slot + " +1");
                int jmpBack = cb.emitJumpPlaceholder(0xA7, "goto");
                cb.patchJump(jmpBack, loopStart);
                cb.patchJump(jmpDone, cb.pos());
            } else if (stmt instanceof ExprStmt es) {
                EnkelType ty = emitExpr(es.expr(), cb, locals, localTypes);
                if (ty != EnkelType.VOID) cb.op(0x57, "pop");
            }
        }

        private EnkelType emitExpr(
                Expr expr,
                CodeBuilder cb,
                Map<String, Integer> locals,
                Map<String, EnkelType> localTypes
        ) throws IOException {
            if (expr instanceof IntLitExpr lit) {
                int v = lit.val();
                if (v >= -1 && v <= 5) cb.op(0x03 + v, "iconst_" + v);
                else if (v >= -128 && v <= 127) cb.opByte(0x10, v, "bipush");
                else if (v >= -32768 && v <= 32767) cb.opShort(0x11, v, "sipush");
                else cb.opByte(0x12, cp.intConst(v), "ldc");
                return EnkelType.INT;
            }
            if (expr instanceof StrLitExpr s) {
                int idx = cp.stringConst(s.val());
                if (idx < 256) cb.opByte(0x12, idx, "ldc");
                else cb.opShort(0x13, idx, "ldc_w");
                return EnkelType.STRING;
            }
            if (expr instanceof VarRefExpr vr) {
                int slot = locals.get(vr.name());
                EnkelType ty = localTypes.get(vr.name());
                if (ty == EnkelType.STRING) cb.opByte(0x19, slot, "aload");
                else cb.opByte(0x15, slot, "iload");
                return ty;
            }
            if (expr instanceof CallExpr call) {
                FuncDecl target = fnMap.get(call.fnName());
                if (target == null) throw new RuntimeException("Unknown function: " + call.fnName());
                for (Expr arg : call.args()) emitExpr(arg, cb, locals, localTypes);
                int mref = cp.methodRef(className, target.name(), descriptorFor(target));
                cb.opShort(0xB8, mref, "invokestatic " + target.name());
                return target.returnType();
            }
            if (expr instanceof BinOpExpr b) {
                emitExpr(b.left(), cb, locals, localTypes);
                emitExpr(b.right(), cb, locals, localTypes);
                switch (b.op()) {
                    case "+" -> cb.op(0x60, "iadd");
                    case "-" -> cb.op(0x64, "isub");
                    case "*" -> cb.op(0x68, "imul");
                    case "/" -> cb.op(0x6C, "idiv");
                    case "%" -> cb.op(0x70, "irem");
                    case "==", "!=", "<", ">", "<=", ">=" -> {
                        int branchOp = switch (b.op()) {
                            case "==" -> 0x9F; // if_icmpeq
                            case "!=" -> 0xA0; // if_icmpne
                            case "<"  -> 0xA1; // if_icmplt
                            case ">=" -> 0xA2; // if_icmpge
                            case ">"  -> 0xA3; // if_icmpgt
                            default   -> 0xA4; // if_icmple
                        };
                        int jmpTrue = cb.emitJumpPlaceholder(branchOp, "if_cmp");
                        cb.op(0x03, "iconst_0");
                        int jmpEnd = cb.emitJumpPlaceholder(0xA7, "goto");
                        cb.patchJump(jmpTrue, cb.pos());
                        cb.op(0x04, "iconst_1");
                        cb.patchJump(jmpEnd, cb.pos());
                    }
                }
                return EnkelType.INT;
            }
            throw new RuntimeException("Unhandled expr: " + expr);
        }

        private byte[] buildMethodBytes(
                int accessFlags, int nameIdx, int descIdx, int codeAttrNameIdx,
                int maxStack, int maxLocals, CodeBuilder cb
        ) throws IOException {
            byte[] codeBytes = cb.code.toByteArray();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(baos);
            dos.writeShort(accessFlags);
            dos.writeShort(nameIdx);
            dos.writeShort(descIdx);
            dos.writeShort(1); // attributes_count = 1 (Code)
            dos.writeShort(codeAttrNameIdx);
            dos.writeInt(2 + 2 + 4 + codeBytes.length + 2 + 2);
            dos.writeShort(maxStack);
            dos.writeShort(maxLocals);
            dos.writeInt(codeBytes.length);
            dos.write(codeBytes);
            dos.writeShort(0); // exception_table_length
            dos.writeShort(0); // code sub-attributes_count
            return baos.toByteArray();
        }
    }

    static class InMemoryClassLoader extends ClassLoader {
        Class<?> loadFromBytes(String name, byte[] bytes) {
            return defineClass(name, bytes, 0, bytes.length);
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Enkel JVM Language Compiler (Real .class Bytecode Emitter) ===");

        String enkelSource = """
            class EnkelDemo {
              squareAndAdd(int a, int b) -> int {
                return a * a + b
              }

              fact(int n) -> int {
                if n <= 1 {
                  return 1
                }
                return n * fact(n - 1)
              }

              main(string[] args) {
                print "Hello from Enkel on the real JDK 21 JVM!"
                var x = squareAndAdd(4, 9)
                print x
                var sum = 0
                for i from 1 to 5 {
                  sum = sum + i
                }
                print sum
                print fact(5)
              }
            }
            """;

        List<Token> tokens = lex(enkelSource);
        ClassDecl ast = new Parser(tokens).parseClass();
        EnkelBytecodeCompiler compiler = new EnkelBytecodeCompiler();
        byte[] classBytes = compiler.compile(ast);

        System.out.printf("Compiled EnkelDemo.class: %d bytes (magic=0x%02X%02X%02X%02X)%n",
                classBytes.length, classBytes[0], classBytes[1], classBytes[2], classBytes[3]);
        for (String line : compiler.disassemblyLog) {
            System.out.println("  " + line);
        }

        // Load and execute the compiled bytecode natively on the host JVM!
        Class<?> loadedClass = new InMemoryClassLoader().loadFromBytes("EnkelDemo", classBytes);
        Method mainMethod = loadedClass.getMethod("main", String[].class);

        PrintStream origOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            mainMethod.invoke(null, (Object) new String[0]);
        } finally {
            System.setOut(origOut);
        }

        String actualOutput = captured.toString(StandardCharsets.UTF_8).replace("\r\n", "\n").trim();
        System.out.println("\nLive JVM Execution Output:\n" + actualOutput);

        String expectedOutput = String.join("\n",
                "Hello from Enkel on the real JDK 21 JVM!",
                "25",
                "15",
                "120");
        if (!actualOutput.equals(expectedOutput)) {
            throw new AssertionError("Expected:\n" + expectedOutput + "\nGot:\n" + actualOutput);
        }

        // Also invoke compiled Enkel methods directly via reflection
        Method factFn = loadedClass.getMethod("fact", int.class);
        int fact6 = (int) factFn.invoke(null, 6);
        if (fact6 != 720) throw new AssertionError("fact(6) expected 720, got " + fact6);
        System.out.println("\nDirect JVM invocation EnkelDemo.fact(6) = " + fact6 + " (PASS)");
        System.out.println("All Enkel JVM bytecode generation & execution tests passed!");
    }
}
