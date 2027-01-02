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
import java.time.Instant;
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
            "(java.net.URL. \"https://example.com\")",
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
    void betweenifyTrickWorks() throws Exception {
        String trick = "(fn [a] (let [ split (str/split a (re-pattern \"\\\\s+\")) emotes (repeatedly (fn [] (rand-nth [\" <:wight:386528662033530883> \" \" <:spitty_boi:514854122693066766> \"]))) ] (str (apply str (interleave emotes split)) (first emotes))))";
        ExecutionResult res = evalOk(trick, false, Collections.emptyMap(), new StringWriter(), "hello world");
        assertInstanceOf(String.class, res.result());
        String s = (String) res.result();
        assertTrue(s.contains("hello") && s.contains("world"), "Expected words preserved, got: " + s);
        assertTrue(s.contains("<:wight:") || s.contains("<:spitty_boi:"), "Expected emotes interleaved, got: " + s);
    }

    @Test
    void meTrickDateTimeFormatterAndEmbedWork() throws Exception {
        String trick = "(fn [] (let [u *author*\n"
                + "      presence (u :presence)\n"
                + "      pcolor ({\"ONLINE\" [110, 242, 77] \"IDLE\" [237, 207, 61] \"DND\" [209, 50, 52] \"OFFLINE\" [178, 178, 178]} (presence :status)) ]\n"
                + "    (as->\n"
                + "      (embed-create (u :nick) (str \"Joined: \" (-> (java.time.format.DateTimeFormatter/ofPattern \"yyyy-MM-dd HH\\\\:mm\\\\:ss\") (.withZone java.time.ZoneOffset/UTC) (.format (u :joined))))) $\n"
                + "      (embed-thumb $ (u :avatar))\n"
                + "      (apply embed-color $ pcolor)\n"
                + "      (embed-field $ (str/capitalize (presence :activity)) (or (presence :text) \"Nothing\") true)\n"
                + "      (if (= \"STREAMING\" (presence :activity)) (embed-field $ \"Stream Link\" (presence :streamurl) true) $)\n"
                + "      (if (> (count (u :roles)) 1) (embed-field $ \"Roles:\" (->> u :roles (map *roles*) (map :id) (filter (fn [id] (not= id (*guild* :id)))) (map (fn [id] (str \"<@&\" id \"> (ID: \" id \")\"))) (str/join \"\\n\")) false) $))))";

        Instant joined = Instant.parse("2024-03-15T12:34:56Z");
        Object presence = Clojure.read("{:status \"ONLINE\" :activity \"PLAYING\" :text \"Minecraft\"}");
        Object author = Clojure.var("clojure.core", "assoc").invoke(
                Clojure.read("{:nick \"Alice\" :avatar \"https://example.com/a.png\" :roles [1 2]}"),
                Clojure.read(":joined"), joined,
                Clojure.read(":presence"), presence);
        Object roles = Clojure.read("{1 {:id 1} 2 {:id 2}}");
        Object guild = Clojure.read("{:id 1}");

        ExecutionResult res = evalOk(trick, false,
                Map.of("*author*", author, "*roles*", roles, "*guild*", guild),
                new StringWriter());
        assertInstanceOf(EmbedCreator.EmbedBuilder.class, res.result());
        EmbedCreateSpec spec = ((EmbedCreator.EmbedBuilder) res.result()).build().get().build();

        assertEquals("Alice", spec.title().get());
        assertEquals("Joined: 2024-03-15 12\\:34\\:56", spec.description().get());
        assertEquals(Color.of(110, 242, 77), spec.color().get());
        assertEquals("https://example.com/a.png", spec.thumbnail().get());
        assertEquals(2, spec.fields().size());
        assertEquals("Playing", spec.fields().get(0).name());
        assertEquals("Minecraft", spec.fields().get(0).value());
        assertEquals("Roles:", spec.fields().get(1).name());
        assertEquals("<@&2> (ID: 2)", spec.fields().get(1).value());
    }

    @Test
    void allowlistedUtilityClassesWork() throws Exception {
        assertEquals("a+b%26c",
                evalOk("(java.net.URLEncoder/encode \"a b&c\" java.nio.charset.StandardCharsets/UTF_8)").result());
        assertEquals(3L,
                evalOk("(.between java.time.temporal.ChronoUnit/DAYS (java.time.LocalDate/of 2025 1 1) (java.time.LocalDate/of 2025 1 4))").result());
        assertEquals("aGVsbG8=",
                evalOk("(.encodeToString (java.util.Base64/getEncoder) (.getBytes \"hello\" java.nio.charset.StandardCharsets/UTF_8))").result());
        assertEquals(0xFF0080L,
                evalOk("(bit-and (.getRGB (java.awt.Color/decode \"#ff0080\")) 0xFFFFFF)").result());
        assertEquals("ff",
                evalOk("(.toString (java.math.BigInteger. \"255\") 16)").result());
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
