package com.tterrag.k9.commands;

import com.tterrag.k9.K9;
import com.tterrag.k9.commands.api.Command;
import com.tterrag.k9.commands.api.CommandBase;
import com.tterrag.k9.commands.api.CommandContext;
import com.tterrag.k9.util.annotation.Nullable;
import discord4j.core.object.entity.PartialMember;
import discord4j.core.object.entity.User;
import discord4j.core.spec.EmbedCreateSpec;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;
import org.jruby.RubyIO;
import org.jruby.embed.ScriptingContainer;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

@Slf4j
@Command
public class CommandDrama extends CommandBase {
    
    private final ScriptingContainer sc = new ScriptingContainer();
    private final @Nullable Object draminator;

    public CommandDrama() {
        super("drama", false);
        InputStream script = K9.class.getResourceAsStream("/mcdrama/draminate.rb");
        if (script != null) {
            draminator = sc.runScriptlet(new InputStreamReader(script), "draminate.rb");
        } else {
            draminator = null;
        }
        InputStream dramaversion = K9.class.getResourceAsStream("/mcdrama/.dramaversion");
        String version = null;
        if (dramaversion != null) {
            try {
                var lines = IOUtils.readLines(dramaversion, StandardCharsets.UTF_8);
                if (!lines.isEmpty())
                    version = lines.getFirst();
            } catch (UncheckedIOException e) {
                log.error("Error reading dramaversion file.", e);
            }
        }
        if (version == null) {
            Process proc;
            try {
                proc = Runtime.getRuntime().exec(new String[]{"git", "submodule", "--quiet", "foreach", "git", "rev-parse", "--short", "HEAD"});
                proc.waitFor();

                var lines = IOUtils.readLines(proc.getInputStream(), StandardCharsets.UTF_8);
                if (!lines.isEmpty())
                    version = lines.getFirst();
            } catch (IOException | UncheckedIOException | InterruptedException e) {
                log.error("Error reading dramaversion file.", e);
            }
        }
        if (version != null) {
            sc.callMethod(draminator, "set_current_version", version);
        }
    }
    
    @Override
    public Mono<?> process(CommandContext ctx) {
        if (draminator != null) {
            sc.callMethod(draminator, "set_file_fetcher", new FileFetcher(sc));
            BigInteger seed = (BigInteger) sc.callMethod(sc.get("Random"), "new_seed");
            String version = (String) sc.callMethod(draminator, "current_version");
            sc.callMethod(sc.get("Random"), "srand", seed);
            String drama = ((String) sc.callMethod(draminator, "draminate")).replaceAll("(\\r\\n|\\r|\\n)", "");
            
            return ctx.getMember()
                .map(PartialMember::getDisplayName)
                .switchIfEmpty(Mono.justOrEmpty(ctx.getAuthor().map(User::getUsername)))
                .map(name -> 
                    EmbedCreateSpec.builder()
                        .title(name + " started some drama!")
                        .url("https://ftb-drama.herokuapp.com/" + version + "/" + seed.toString(36))
                        .description(drama)
                        .build())
                .flatMap(ctx::reply);
        } else {
            return ctx.error("Sorry, the drama command is not set up properly. Contact your bot admin!");
        }
    }
    
    @Override
    public String getDescription(CommandContext ctx) {
        return "Creates some drama.";
    }

    public record FileFetcher(ScriptingContainer sc) {
        @SuppressWarnings("unused")
        public RubyIO open(String path) {
            return new RubyIO(sc.getProvider().getRuntime(), Objects.requireNonNull(K9.class.getResourceAsStream("/mcdrama/" + path)));
        }
    }
}
