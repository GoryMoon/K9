package com.tterrag.k9.commands;

import clojure.java.api.Clojure;
import clojure.lang.*;
import com.google.common.base.Joiner;
import com.google.common.base.Strings;
import com.tterrag.k9.K9;
import com.tterrag.k9.commands.CommandQuote.Quote;
import com.tterrag.k9.commands.CommandTrick.TrickData;
import com.tterrag.k9.commands.api.Command;
import com.tterrag.k9.commands.api.CommandBase;
import com.tterrag.k9.commands.api.CommandContext;
import com.tterrag.k9.commands.api.Flag;
import com.tterrag.k9.listeners.CommandListener;
import com.tterrag.k9.trick.Trick;
import com.tterrag.k9.util.*;
import com.tterrag.k9.util.annotation.NonNull;
import com.tterrag.k9.util.annotation.Nullable;
import discord4j.common.util.Snowflake;
import discord4j.core.object.Embed;
import discord4j.core.object.Embed.*;
import discord4j.core.object.entity.*;
import discord4j.core.object.entity.channel.GuildChannel;
import discord4j.core.object.entity.channel.MessageChannel;
import discord4j.core.object.entity.channel.TextChannel;
import discord4j.core.object.presence.Activity;
import discord4j.core.object.presence.Presence;
import discord4j.rest.http.client.ClientException;
import discord4j.rest.util.Image.Format;
import discord4j.rest.util.Permission;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.math.NumberUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.util.function.Tuple2;
import reactor.util.function.Tuples;

import java.io.InputStreamReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Command
public class CommandClojure extends CommandBase {

    static final class SandboxTimeoutError extends Error {
        SandboxTimeoutError() {
            super("Clojure execution timed out");
        }
    }

    record ExecutionResult(@Nullable Object result, boolean deleteSelf) {
        static ExecutionResult from(APersistentMap map) {
            return new ExecutionResult(map.get(Clojure.read(":res")), Boolean.TRUE.equals(map.get(Clojure.read(":delete-self"))));
        }
    }

    private static final long SANDBOX_TIMEOUT_MS = 2000L;

    private static final Flag FLAG_NOFN = new SimpleFlag('l', "literal", "Used to force result to be interpreted literally, will not attempt to invoke as a function even if the code returns an IFn", false);

    private static final SentenceArgument ARG_EXPR = new SentenceArgument("expression", "The clojure expression to evaluate.", true);

    private static final AtomicInteger SANDBOX_THREAD_COUNT = new AtomicInteger(0);

    private final ExecutorService sandboxExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "K9-Clojure-Sandbox-" + SANDBOX_THREAD_COUNT.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    private final Object sandbox;
    private final IFn evalSandboxFn;

    @SneakyThrows
    public CommandClojure() {
        super("clj", false);

        /* == Setting up Context == */

        // Defining all the context vars and the functions to bind them for a given CommandContext

        // A simple function that returns a map representing a user, given an User
        @SuppressWarnings("deprecation")
        TypeBinding<Member> memberBinding = new TypeBinding<Member>("Member")
                    .bind("id", m -> m.getId().asLong())
                    .bind("name", Member::getUsername)
                    .bind("nick", Member::getDisplayName)
                    .bindOptional("global_name", Member::getGlobalName, String.class)
                    .bind("discriminator",  Member::getDiscriminator) // Deprecated
                    .bind("bot", Member::isBot)
                    .bind("avatar", Member::getAvatarUrl)
                    .bindOptional("joined", Member::getJoinTime, Instant.class)
                    .bindRecursive("presence", m -> m.getPresence().block(), new TypeBinding<Presence>("Presence")
                        .bind("status", p -> p.getStatus().toString())
                        .bindRecursiveOptional("activity", Presence::getActivity, new TypeBinding<Activity>("Activity")
                                .bind("type", a -> a.getType().toString())
                                .bind("name", Activity::getName)
                                .bindOptional("stream_url", Activity::getStreamingUrl, String.class)
                                .bindOptional("start", Activity::getStart, Instant.class)
                                .bindOptional("end", Activity::getEnd, Instant.class)
                                .bindOptional("application_id", a -> a.getApplicationId().map(Snowflake::asLong), Long.class)
                                .bindOptional("details", Activity::getDetails, String.class)
                                .bindOptional("state", Activity::getState, String.class)
                                .bindOptional("party_id", Activity::getPartyId, String.class)
                                .bindOptionalLong("party_size", Activity::getCurrentPartySize)
                                .bindOptionalLong("max_party_size", Activity::getMaxPartySize)
                                .bindOptional("large_image", ActivityUtil::getLargeImageUrl, String.class)
                                .bindOptional("large_text", Activity::getLargeText, String.class)
                                .bindOptional("small_image", ActivityUtil::getSmallImageUrl, String.class)
                                .bindOptional("small_text", Activity::getSmallText, String.class)))
                    .bind("roles", m -> m.getRoles().collectList().map(roles -> roles.stream()
                                .sorted(Comparator.comparing(Role::getRawPosition).reversed())
                                .map(Role::getId)
                                .mapToLong(Snowflake::asLong)
                                .toArray())
                            .block());

        // Set up global context vars

        // Create an easily accessible map for the sending user
        addContextVar("author", ctx -> ctx.getMember().map(m -> TypeBindingPersistentMap.create(memberBinding, m)));

        // Add a lookup function for looking up an arbitrary user in the guild
        addContextVar("users", ctx -> ctx.getGuild()
                .map(guild -> new AFn() {

            @Override
            public @Nullable Object invoke(Object id) {
                return guild.getClient().getMemberById(guild.getId(), Snowflake.of(((Number)id).longValue()))
                        .map(m -> TypeBindingPersistentMap.create(memberBinding, m))
                        .single()
                        .onErrorMap(NoSuchElementException.class, e -> new IllegalArgumentException("Could not find user for ID"))
                        .block();
            }
            
            @Override
            public String toString() {
                return "Function:\n\tUser ID -> Member\n\nSee Also: `*author*`";
            }
        }));
        
        addContextVar("roles", ctx -> ctx.getGuild().map(guild -> new AFn() {
            
            final TypeBinding<Role> binding = new TypeBinding<Role>("Role")
                    .bind("id", r -> r.getId().asLong())
                    .bind("name", Role::getName)
                    .bind("color", r -> new int[] {r.getPrimaryColor().getRed(), r.getPrimaryColor().getGreen(), r.getPrimaryColor().getBlue()})
                    .bind("hoisted", Role::isHoisted)
                    .bind("mentionable", Role::isMentionable)
                    .bind("everyone", Role::isEveryone);
            
            @Override
            public Object invoke(Object id) {
                Role ret = guild.getRoleById(Snowflake.of(((Number) id).longValue())).block();
                if (ret == null) {
                    throw new IllegalArgumentException("Could not find role for ID");
                }
                return TypeBindingPersistentMap.create(binding, ret);
            }
            
            @Override
            public String toString() {
                return "Function:\n\tRole ID -> Role\n\n" + binding;
            }
        }));
        
        TypeBinding<MessageChannel> channelBinding = new TypeBinding<MessageChannel>("Channel")
              .bind("id", c -> c.getId().asLong())
              .bind("type", c -> c.getType().toString())
              .bindOptional("name", channel -> Optional.of(channel).filter(c -> c instanceof GuildChannel).map(c -> ((GuildChannel) c).getName()), String.class)
              .bindOptional("category", channel -> Optional.of(channel).filter(c -> c instanceof TextChannel).flatMap(c -> ((TextChannel)c).getCategoryId()).map(Snowflake::asLong), long.class)
              .bindOptional("topic", channel -> Optional.of(channel).filter(c -> c instanceof TextChannel).map(c -> ((TextChannel)c).getTopic()), String.class)
              .bindOptional("nsfw", channel -> Optional.of(channel).filter(c -> c instanceof TextChannel).map(c -> ((TextChannel)c).isNsfw()), boolean.class)
              .bindOptional("rate_limit", channel -> Optional.of(channel).filter(c -> c instanceof TextChannel).map(c -> ((TextChannel)c).getRateLimitPerUser()), long.class);

        // Simple data bean representing the current channel
        addContextVar("channel", ctx -> ctx.getChannel().map(c -> TypeBindingPersistentMap.create(channelBinding, c)));
        
        TypeBinding<Guild> guildBinding = new TypeBinding<Guild>("Guild")
                .bind("id", g -> g.getId().asLong())
                .bind("name", Guild::getName)
                .bindOptional("icon", g -> g.getIconUrl(Format.WEB_P), String.class)
                .bindOptional("splash", g -> g.getSplashUrl(Format.WEB_P), String.class)
                .bind("owner", g -> g.getOwnerId().asLong())
                .bind("locale", g -> g.getPreferredLocale().toLanguageTag())
                .bind("region", g -> "deprecated")
                .bind("member_count", Guild::getMemberCount);

        // Simple data bean representing the current guild
        addContextVar("guild", ctx -> ctx.getGuild().map(g -> TypeBindingPersistentMap.create(guildBinding, g)));
        
        TypeBinding<Message> messageBinding = new TypeBinding<Message>("Message")
                .bind("id", m -> m.getId().asLong())
                .bind("channel", m -> m.getChannelId().asLong())
                .bindOptional("author", m -> m.getAuthor().map(User::getId).map(Snowflake::asLong), long.class)
                .bind("content", Message::getContent, String.class)
                .bind("timestamp", Message::getTimestamp)
                .bindOptional("edited_timestamp", Message::getEditedTimestamp, Instant.class)
                .bind("tts", Message::isTts)
                .bind("user_mentions", m -> m.getUserMentionIds().stream().mapToLong(Snowflake::asLong).toArray())
                .bind("role_mentions", m -> m.getRoleMentionIds().stream().mapToLong(Snowflake::asLong).toArray())
                .bindRecursiveMany("attachments", Message::getAttachments, new TypeBinding<Attachment>("Attachment")
                        .bind("id", a -> a.getId().asLong())
                        .bind("filename", Attachment::getFilename)
                        .bind("size", Attachment::getSize)
                        .bind("url", Attachment::getUrl)
                        .bind("proxy_url", Attachment::getProxyUrl)
                        .bindOptionalInt("height", Attachment::getHeight)
                        .bindOptionalInt("width", Attachment::getWidth)
                        .bind("spoiler", Attachment::isSpoiler))
                .bindRecursiveMany("embeds", Message::getEmbeds, new TypeBinding<Embed>("Embed")
                        .bindOptional("title", Embed::getTitle, String.class)
                        .bind("type", e -> e.getType().toString())
                        .bindOptional("description", Embed::getDescription, String.class)
                        .bindOptional("url", Embed::getUrl, String.class)
                        .bindOptional("timestamp", Embed::getTimestamp, Instant.class)
                        .bindOptional("color", e -> e.getColor().map(c -> new int[] {c.getRed(), c.getGreen(), c.getBlue()}), int[].class)
                        .bindRecursiveOptional("footer", Embed::getFooter, new TypeBinding<Footer>("Footer")
                                .bind("text", Footer::getText)
                                .bindOptional("icon", Footer::getIconUrl, String.class)
                                .bindOptional("icon_proxy_url", Footer::getProxyIconUrl, String.class))
                        .bindRecursiveOptional("image", Embed::getImage, new TypeBinding<Image>("Image")
                                .bind("url", Image::getUrl)
                                .bind("proxy_url", Image::getProxyUrl)
                                .bind("height", Image::getHeight)
                                .bind("width", Image::getWidth))
                        .bindRecursiveOptional("thumbnail", Embed::getThumbnail, new TypeBinding<Thumbnail>("Thumbnail")
                                .bind("url", Thumbnail::getUrl)
                                .bind("proxy_url", Thumbnail::getProxyUrl)
                                .bind("height", Thumbnail::getHeight)
                                .bind("width", Thumbnail::getWidth))
                        .bindRecursiveOptional("video", Embed::getVideo, new TypeBinding<Video>("Video")
                                .bind("url", Video::getUrl)
                                .bind("height", Video::getHeight)
                                .bind("width", Video::getWidth))
                        .bindRecursiveOptional("provider", Embed::getProvider, new TypeBinding<Provider>("Provider")
                                .bindOptional("name", Provider::getName, String.class)
                                .bindOptional("url", Provider::getUrl, String.class))
                        .bindRecursiveOptional("author", Embed::getAuthor, new TypeBinding<Author>("Author")
                                .bindOptional("name", Author::getName, String.class)
                                .bindOptional("url", Author::getUrl, String.class)
                                .bindOptional("icon_url", Author::getIconUrl, String.class)
                                .bindOptional("icon_proxy_url", Author::getProxyIconUrl, String.class))
                        .bindRecursiveMany("fields", Embed::getFields, new TypeBinding<Field>("Field")
                                .bind("name", Field::getName)
                                .bind("value", Field::getValue)
                                .bind("inline", Field::isInline)));

        // Add the current message
        addContextVar("message", ctx -> Mono.just(ctx.getMessage()).map(m -> TypeBindingPersistentMap.create(messageBinding, m)));

        // Provide a lookup function for ID->message (fetches channels lazily on invocation)
        addContextVar("messages", ctx -> Mono.just(new AFn() {

            @Override
            public @Nullable Object invoke(Object arg1) {
                return ctx.getGuild()
                        .flatMapMany(g -> g.getChannels().ofType(MessageChannel.class))
                        .switchIfEmpty(ctx.getChannel())
                        .filterWhen(c -> Mono.just(c)
                                .ofType(GuildChannel.class)
                                .flatMap(gc -> gc.getEffectivePermissions(ctx.getAuthorId().get()))
                                .map(p -> p.contains(Permission.VIEW_CHANNEL))
                                .defaultIfEmpty(true))
                        .flatMap(c -> c.getMessageById(Snowflake.of(((Number) arg1).longValue()))
                                .onErrorResume(ClientException.class, $ -> Mono.empty()))
                        .next()
                        .switchIfEmpty(ctx.error(new IllegalArgumentException("No message found")))
                        .map(m -> TypeBindingPersistentMap.create(messageBinding, m))
                        .block();
            }

            @Override
            public String toString() {
                return "Function:\n\tMessage ID -> Message\n\nSee Also: `*message*`";
            }
        }));
        
        TypeBinding<GuildEmoji> emoteBinding = new TypeBinding<GuildEmoji>("Emote")
                .bind("id", e -> e.getId().asLong())
                .bind("name", GuildEmoji::getName)
                .bind("animated", GuildEmoji::isAnimated)
                .bind("managed", GuildEmoji::isManaged)
                .bind("requires_colons", GuildEmoji::requiresColons)
                .bind("image", GuildEmoji::getImageUrl)
                .bind("formatted", GuildEmoji::asFormat)
                .bind("roles", e -> e.getRoleIds().stream().mapToLong(Snowflake::asLong).toArray())
                // This is broken in D4J, dummy out for now
                .bindOptional("creator", e -> Optional.empty(), long.class);//e.getUser().onErrorResume($ -> Mono.empty()).blockOptional().map(User::getId), long.class);
        
        addContextVar("emotes", ctx -> ctx.getGuild().map(guild -> new AFn() {
           
            @Override
            public Object invoke() {
                return PersistentVector.create(guild.getEmojiIds().stream().map(Snowflake::asLong).toArray());
            }

            @Override
            public Object invoke(Object arg1) {
                GuildEmoji emote = guild.getEmojiById(Snowflake.of(((Number)arg1).longValue())).block();
                if (emote == null) {
                    throw new IllegalArgumentException("No emote found");
                }
                return TypeBindingPersistentMap.create(emoteBinding, emote);
            }
            
            @Override
            public String toString() {
                return "Function:\n\t() -> list of emote IDs\n\tID -> Emote\n\n" + emoteBinding;
            }
        }));

        // A function for looking up quotes, given an ID, or pass no arguments to return a vector of valid quote IDs
        addContextVar("quotes", ctx -> Mono.justOrEmpty(ctx.getK9().getCommands().findCommand(ctx, "quote"))
                .cast(CommandQuote.class)
                .transform(Monos.mapOptional(cmd -> cmd.getData(ctx)))
                .map(data -> 

            new AFn() {
                
                final TypeBinding<Quote> binding = new TypeBinding<Quote>("Quote")
                        .bind("quote", Quote::getQuote)
                        .bind("quotee", Quote::getQuotee)
                        .bind("owner", Quote::getOwner)
                        .bind("weight", Quote::getWeight)
                        .bind("formatted", q -> q.print(false))
                        .bind("formatted_compact", q -> q.print(true))
                        .bind("id", q -> 0);

                @Override
                public Object invoke() {
                    return PersistentVector.create(data.keySet());
                }
    
                @Override
                public Object invoke(Object arg1) {
                    Quote q = data.get(((Number)arg1).intValue());
                    if (q == null) {
                        throw new IllegalArgumentException("No quote for ID " + arg1);
                    }
                    return TypeBindingPersistentMap.create(binding.bind("id", $ -> arg1), q);
                }
                
                @Override
                public String toString() {
                    return "Function:\n\t() -> list of quote IDs\n\tID -> Quote\n\n" + binding;
                }
            }
        ));

        // A function for looking up tricks, given a name. Optionally pass "true" as second param to force global lookup
        addContextVar("tricks", ctx -> Mono.justOrEmpty(ctx.getK9().getCommands().findCommand(ctx, "trick"))
                .cast(CommandTrick.class)
                .transform(Monos.mapOptional(cmd -> cmd.getData(ctx)
                        .map(data -> new AFn() {
                            
            final TypeBinding<TrickData> binding = new TypeBinding<TrickData>("Trick")
                    .bind("type", td -> td.type().toString())
                    .bind("owner", TrickData::owner)
                    .bind("content", TrickData::input)
                    .bind("func", td -> null, AFn.class);
            
            @Override
            public Object invoke() {
                return PersistentVector.create(data.keySet());
            }

            @Override
            public Object invoke(Object name) {
                return invoke(name, false);
            }

            @Override
            public Object invoke(Object name, Object global) {
                return TypeBindingPersistentMap.create(binding.bind("func", td -> {
                    Trick t = cmd.getTrick((String) name, ctx.getGuildId().orElse(null), td, (Boolean) global);
                    // Return a function which allows invoking the trick
                    return new AFn() {
    
                        @Override
                        public @Nullable Object invoke() {
                            return invoke(PersistentVector.create());
                        }
    
                        @Override
                        public @Nullable Object invoke(Object args) {
                            return t.process(ctx, (Object[]) Clojure.var("clojure.core", "to-array").invoke(args)).block();
                        }
                        
                        @Override
                        public String toString() {
                            return "AFn - Trick Executor";
                        }
                    };
                }, AFn.class), cmd.getTrickData(data, (String) name, (Boolean) global));
            }
            
            @Override
            public String toString() {
                return "Function:\n\t() -> list of trick names\n\tTrick Name -> Trick\n\t(Trick Name, Global) -> Trick\n\n" + binding;
            }
        }))));
        
        // Used only by us, to delete the invoking message after sandbox is finished
        addContextVar("delete-self", ctx -> Mono.just(new Atom(false)));

        // Load our host-side SCI bridge namespace
        Clojure.var("clojure.core", "require").invoke(Clojure.read("k9.sci-sandbox"));
        IFn createSandboxFn = Clojure.var("k9.sci-sandbox", "create-sandbox");
        this.evalSandboxFn = Clojure.var("k9.sci-sandbox", "eval-sandbox");

        String initSource = Joiner.on('\n').join(
                IOUtils.readLines(Objects.requireNonNull(K9.class.getResourceAsStream("/sandbox-init.clj")), StandardCharsets.UTF_8));

        AFn timeoutErrorFn = new AFn() {
            @Override
            public Object invoke() {
                throw new SandboxTimeoutError();
            }
        };

        this.sandbox = createSandboxFn.invoke(new ArrayList<>(contextVars.keySet()), initSource, timeoutErrorFn);
    }

    private final Map<String, Function<@NonNull CommandContext, Mono<?>>> contextVars = new LinkedHashMap<>();

    private void addContextVar(String name, Function<@NonNull CommandContext, Mono<?>> factory) {
        contextVars.put("*" + name + "*", factory);
    }

    @Override
    public void onShutdown() {
        sandboxExecutor.shutdownNow();
    }

    @Override
    public Mono<?> process(CommandContext ctx) {
        return exec(ctx, ctx.getArg(ARG_EXPR))
                .map(msg -> msg.withContent(Strings.nullToEmpty(msg.getContent())))
                .flatMap(ctx::reply);
    }

    private static final Pattern SCI_ARITY_PATTERN = Pattern.compile("Wrong number of args \\((\\d+)\\) passed to:");

    APersistentMap eval(String code, boolean noFn, Map<String, Object> bindings, StringWriter outWriter, long timeoutMs, Object... args) throws Exception {
        Map<String, Object> effectiveBindings = new HashMap<>(bindings);
        effectiveBindings.putIfAbsent("*delete-self*", new Atom(false));

        String form = "(exec " + code + " " + noFn + " " + parseArgs(args) + ")";
        LineNumberingPushbackReader inReader = new LineNumberingPushbackReader(new InputStreamReader(System.in)) {
            @Override
            public int read() {
                throw new UnsupportedOperationException("No standard input available.");
            }
        };

        Future<Object> future = sandboxExecutor.submit(() ->
                evalSandboxFn.invoke(sandbox, form, PersistentArrayMap.create(effectiveBindings), outWriter, inReader, timeoutMs));
        try {
            return (APersistentMap) future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw e;
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw e;
        }
    }

    public Mono<BakedMessage> exec(CommandContext ctx, String code, Object... args) {
        StringWriter sw = new StringWriter();

        return Flux.fromIterable(contextVars.entrySet())
            .flatMap(e -> e.getValue().apply(ctx).map(v -> Tuples.of(e.getKey(), v)))
            .collectMap(Tuple2::getT1, Tuple2::getT2, HashMap::new)
            .flatMap(bindings -> Mono.fromCallable(() -> eval(code, ctx.hasFlag(FLAG_NOFN), bindings, sw, SANDBOX_TIMEOUT_MS, args))
                    .subscribeOn(Schedulers.boundedElastic()))
            .onErrorMap(e -> {
                log.error("Clojure error trace: ", e);
                return unwrapSandboxError(e);
            })
            .onErrorResume(e -> e instanceof TimeoutException || e instanceof SandboxTimeoutError,
                    $ -> ctx.error("That took too long to execute!"))
            .onErrorResume(CommandClojure::isSecurityOrDeniedError,
                    $ -> ctx.error("Sorry, you're not allowed to do that!"))
            .onErrorResume(CommandClojure::isExtraParenError,
                    $ -> ctx.error("Too many closing parentheses."))
            .onErrorResume(e -> extractArityMismatch(e) != null,
                    e -> ctx.error("Incorrect number of arguments (" + extractArityMismatch(e) + ")"))
            .onErrorResume(ctx::error)
            .map(ExecutionResult::from)
            .flatMap(execResult -> {
                Object res = execResult.result();
                BakedMessage msg = new BakedMessage();

                if (res instanceof EmbedCreator.EmbedBuilder builder) {
                    msg = msg.withEmbed(builder.build().get());
                } else if (res instanceof BakedMessage bakedMessage) {
                    msg = bakedMessage;
                } else {
                    if (res == null) {
                        res = sw.getBuffer();
                    }
                    msg = msg.withContent(res.toString());
                }
                if ((msg.getContent() == null || msg.getContent().isEmpty()) && msg.getEmbed() == null) {
                    return ctx.error("Empty result");
                }
                if (execResult.deleteSelf()) {
                    return ctx.getMessage().delete()
                            .thenReturn(msg)
                            .zipWith(ctx.getDisplayName(), (m, name) -> m.withContent((m.getContent() == null ? "\n" : m.getContent() + "\n") + "Sent by: " + name));
                }
                return Mono.just(msg);
            });
    }

    private static Throwable unwrapSandboxError(Throwable e) {
        Throwable cur = e;
        while (cur instanceof ExecutionException && cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur;
    }

    private static boolean isSecurityOrDeniedError(Throwable e) {
        if (e instanceof SecurityException) {
            return true;
        }
        String msg = e.getMessage();
        return msg != null && msg.contains("is not allowed");
    }

    private static boolean isExtraParenError(Throwable e) {
        if (e instanceof ArityException arity && "k9.sandbox/exec".equals(arity.name)) {
            return true;
        }
        String msg = e.getMessage();
        return msg != null && (msg.contains("Unmatched delimiter: )") || msg.contains("k9.sandbox/exec"));
    }

    private static @Nullable String extractArityMismatch(Throwable e) {
        if (e instanceof ArityException arity) {
            return String.valueOf(arity.actual);
        }
        String msg = e.getMessage();
        if (msg != null) {
            var m = SCI_ARITY_PATTERN.matcher(msg);
            if (m.find()) {
                return m.group(1);
            }
        }
        return null;
    }

    static String parseArgs(Object... args) {
        return Arrays.stream(args)
                .map(CommandClojure::asLiteral)
                .collect(Collectors.joining(" "));
    }

    static String asLiteral(@Nullable Object arg) {
        if (arg instanceof String) {
            if (NumberUtils.isCreatable((String) arg)) {
                // Clojure does not handle java literals perfectly, such as strings like "4D",
                // so we parse and re-encode the number as entirely numeric.
                return NumberUtils.createNumber((String) arg).toString();
            }
            return "\"" + ((String)arg).replace("\"", "\\\"") + "\"";
        }
        if (arg != null) {
            return arg.toString();
        } else {
            return "nil";
        }
    }
    
    @Override
    public String getDescription(CommandContext ctx) {
        return "Evaluate some clojure code in a sandboxed REPL.\n\n"
                + "Available context vars: " + Joiner.on(", ").join(contextVars.keySet().stream().map(s -> "`" + s + "`").iterator()) + "."
                + " Run `" + CommandListener.getPrefix(ctx.getGuildId()) + "clj -l [var]` to preview their contents.";
    }
}
