package com.tterrag.k9.commands;

import clojure.java.api.Clojure;
import clojure.lang.APersistentMap;
import clojure.lang.IFn;
import com.tterrag.k9.commands.CommandClojure.ExecutionResult;
import com.tterrag.k9.commands.CommandClojure.SandboxTimeoutError;
import com.tterrag.k9.util.EmbedCreator;
import discord4j.core.spec.EmbedCreateFields;
import discord4j.core.spec.EmbedCreateSpec;
import discord4j.rest.util.Color;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.StringWriter;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

class CommandClojureTest {

    private static CommandClojure clj;

    @BeforeAll
    static void setUp() {
        clj = new CommandClojure();
    }

    @AfterAll
    static void tearDown() {
        if (clj != null) {
            clj.onShutdown();
        }
    }

    private ExecutionResult evalOk(String code) throws Exception {
        return evalOk(code, false, Collections.emptyMap(), new StringWriter());
    }

    private ExecutionResult evalOk(String code, boolean noFn, Map<String, Object> bindings, StringWriter out, Object... args) throws Exception {
        APersistentMap map = clj.eval(code, noFn, bindings, out, 2000L, args);
        return ExecutionResult.from(map);
    }

    @Test
    void basicArithmeticAndCore() throws Exception {
        assertEquals(3L, evalOk("(+ 1 2)").result());
        assertEquals(Clojure.read("{1 3, 2 4}"), evalOk("(zipmap [1 2] [3 4])").result());
    }

    @Test
    void clojureStringAliasWorks() throws Exception {
        assertEquals("compiling", evalOk("(str/lower-case \"Compiling\")").result());
    }

    @ParameterizedTest
    @ValueSource(strings = {"303", "Compiling", "compiling"})
    void xkcdTrickWithArgs(String arg) throws Exception {
        String trick = "(fn [q] (let [comics {\"compiling\" 303} id (if (number? q) q (comics (str/lower-case (str q))))] (str \"https://xkcd.com/\" id \"/\")))";
        ExecutionResult res = evalOk(trick, false, Collections.emptyMap(), new StringWriter(), arg);
        assertEquals("https://xkcd.com/303/", res.result());
    }

    @Test
    void literalFlagPreventsFunctionInvocation() throws Exception {
        ExecutionResult res = evalOk("(fn [x] x)", true, Collections.emptyMap(), new StringWriter());
        assertInstanceOf(IFn.class, res.result());
    }

    @Test
    void mathNumericTowerWorks() throws Exception {
        assertEquals(1024L, evalOk("(math/expt 2 10)").result());
    }

    @Test
    void pprintAndPrintlnCaptureOutput() throws Exception {
        StringWriter out1 = new StringWriter();
        ExecutionResult r1 = evalOk("(println \"hi\")", false, Collections.emptyMap(), out1);
        assertNull(r1.result());
        assertEquals("hi\n", out1.toString());

        StringWriter out2 = new StringWriter();
        ExecutionResult r2 = evalOk("(pp/pprint {:a 1})", false, Collections.emptyMap(), out2);
        assertNull(r2.result());
        assertEquals("{:a 1}\n", out2.toString());
    }

    @Test
    void embedHelpersProduceValidEmbedCreateSpec() throws Exception {
        String expr = """
                (-> (embed-create "Title" "Desc" "F1" "V1" true) \
                (embed-color 255 0 128) \
                (embed-aname "Author") \
                (embed-aurl "https://example.com") \
                (embed-aicon "https://example.com/a.png") \
                (embed-stamp))""";

        ExecutionResult res = evalOk(expr);
        assertInstanceOf(EmbedCreator.EmbedBuilder.class, res.result());

        EmbedCreator.EmbedBuilder builder = (EmbedCreator.EmbedBuilder) res.result();
        EmbedCreateSpec spec = builder.build().get().build();

        assertEquals("Title", spec.title().get());
        assertEquals("Desc", spec.description().get());
        assertEquals(1, spec.fields().size());
        assertEquals("F1", spec.fields().getFirst().name());
        assertEquals("V1", spec.fields().getFirst().value());
        assertTrue(spec.fields().getFirst().inline());
        assertEquals(Color.of(255, 0, 128), spec.color().get());
        EmbedCreateFields.Author author = spec.author();
        assertEquals("Author", author.name());
        assertEquals("https://example.com", author.url());
        assertEquals("https://example.com/a.png", author.iconUrl());
        assertFalse(spec.timestamp().isAbsent());
    }

    @Test
    void deleteSelfDoesNotLeakAcrossCalls() throws Exception {
        ExecutionResult first = evalOk("(do (delete-self) \"bye\")");
        assertEquals("bye", first.result());
        assertTrue(first.deleteSelf());

        ExecutionResult second = evalOk("\"hello\"");
        assertEquals("hello", second.result());
        assertFalse(second.deleteSelf());
    }

    @Test
    void forkIsolatesDefinitionsAcrossCalls() throws Exception {
        assertEquals(42L, evalOk("(do (def secret 42) secret)").result());
        assertThrows(Exception.class, () -> evalOk("secret"));
    }

    @Test
    void contextVarBindingAccessible() throws Exception {
        Object authorMap = Clojure.read("{:name \"Alice\"}");
        ExecutionResult res = evalOk("(:name *author*)", false, Map.of("*author*", authorMap), new StringWriter());
        assertEquals("Alice", res.result());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "(System/exit 0)",
            "(java.lang.Thread/sleep 1000)",
            "(com.tterrag.k9.K9/getVersion)",
            "(java.io.File. \"build.gradle\")",
            "(slurp \"build.gradle\")",
            "(future 1)",
            "(.getDeclaredMethods (.getClass \"a\"))"
    })
    void sandboxBlocksUnsafeCalls(String expr) {
        assertThrows(Throwable.class, () -> evalOk(expr));
    }

    @Test
    void infiniteLoopTimesOut() {
        Throwable t = assertThrows(Throwable.class, () ->
                clj.eval("(loop [] (recur))", false, Collections.emptyMap(), new StringWriter(), 300L));
        assertTrue(isTimeout(t), "Expected timeout error, got: " + t);
    }

    @Test
    void catchExceptionCannotEscapeTimeout() {
        Throwable t = assertThrows(Throwable.class, () ->
                clj.eval("(try (loop [] (recur)) (catch Exception _ :escaped))",
                        false, Collections.emptyMap(), new StringWriter(), 300L));
        assertTrue(isTimeout(t), "Expected timeout error, got: " + t);
    }

    @Test
    void infiniteSequencePrintingIsBounded() throws Exception {
        StringWriter out = new StringWriter();
        evalOk("(println (range))", false, Collections.emptyMap(), out);
        String printed = out.toString();
        assertTrue(printed.contains("..."), "Expected bounded print output, got: " + printed);
        assertTrue(printed.length() < 2000, "Output unexpectedly large: " + printed.length());
    }

    @Test
    void syntaxErrorFailsCleanly() {
        assertThrows(Throwable.class, () -> evalOk("(+ 1 2))"));
    }

    private static boolean isTimeout(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof TimeoutException || cur instanceof SandboxTimeoutError) {
                return true;
            }
            if (cur instanceof ExecutionException) {
                cur = cur.getCause();
            } else {
                cur = cur.getCause();
            }
        }
        return false;
    }
}
