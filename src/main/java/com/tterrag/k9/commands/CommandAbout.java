package com.tterrag.k9.commands;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

import discord4j.core.spec.EmbedCreateFields;
import discord4j.core.spec.EmbedCreateSpec;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.time.DurationFormatUtils;

import com.tterrag.k9.K9;
import com.tterrag.k9.commands.api.Command;
import com.tterrag.k9.commands.api.CommandBase;
import com.tterrag.k9.commands.api.CommandContext;
import com.tterrag.k9.listeners.CommandListener;
import com.tterrag.k9.util.Monos;

import it.unimi.dsi.fastutil.objects.Object2BooleanMap;
import reactor.core.publisher.Mono;

@Command
public class CommandAbout extends CommandBase {
    
    public CommandAbout() {
        super("about", false);
    }

    private final Mono<String> recentChanges = Mono.fromCallable(
            () -> String.join("\n", IOUtils.readLines(
                    Objects.requireNonNull(K9.class.getResourceAsStream("/recent-changes.txt")),
                    StandardCharsets.UTF_8)
            )).cache();
    
    @Override
    public void onRegister(K9 k9) {
        super.onRegister(k9);
        recentChanges.subscribe();
    }

    @Override
    public Mono<?> process(CommandContext ctx) {
        String ver = K9.getVersion();
        Object2BooleanMap<String> status = ctx.getK9().getServices().status();
        StringBuilder statusText = new StringBuilder();
        for (Object2BooleanMap.Entry<String> service : status.object2BooleanEntrySet()) {
            statusText.append(service.getKey()).append(": ").append(service.getBooleanValue() ? "✅" : "❌").append("\n");
        }
        return ctx.getClient().getSelf()
                .transform(Monos.flatZipWith(recentChanges, (u, changes) -> ctx.reply(EmbedCreateSpec.create()
                        .withThumbnail(u.getAvatarUrl())
                        .withDescription("A bot for looking up Minecraft mappings, and other useful things.\nFor more info, try `" + CommandListener.getPrefix(ctx.getGuildId()) + "help`.")
                        .withTitle("K9 " + ver)
                        .withUrl("https://tterrag.com/k9")
                        .withFields(
                                EmbedCreateFields.Field.of("Status", statusText.toString(), false),
                                EmbedCreateFields.Field.of("Uptime", DurationFormatUtils.formatDurationWords((System.currentTimeMillis() - K9.getConnectionTimestamp()), true, false), false),
                                EmbedCreateFields.Field.of("Source", "https://github.com/tterrag1098/K9", false),
                                EmbedCreateFields.Field.of("Recent Changes", changes, false)
                        )
                )));
    }

    @Override
    public String getDescription(CommandContext ctx) {
        return "Provides info about the current version of the bot.";
    }

}
