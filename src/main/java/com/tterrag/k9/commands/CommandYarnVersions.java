package com.tterrag.k9.commands;

import com.tterrag.k9.commands.api.*;
import com.tterrag.k9.mappings.yarn.YarnDownloader;
import discord4j.common.util.Snowflake;
import discord4j.core.spec.EmbedCreateSpec;
import discord4j.rest.util.Color;
import reactor.core.publisher.Mono;

import java.util.List;

@Command
public class CommandYarnVersions extends CommandBase {

    private static final Argument<String> ARG_VERSION = CommandMappings.ARG_VERSION;
    
    private CommandYarn yarnCommand;
    
    public CommandYarnVersions() {
        super("yv", false);
    }
    
    @Override
    public Mono<?> onReady(ReadyContext ctx) {   
        yarnCommand = (CommandYarn) ctx.getK9().getCommands().findCommand((Snowflake) null, "yarn").get();
        return super.onReady(ctx);
    }

    @Override
    public Mono<?> process(CommandContext ctx) {
        return ctx.getArgOrElse(ARG_VERSION, Mono.justOrEmpty(yarnCommand.getData(ctx)))
                .filter(v -> !v.isEmpty())
                .switchIfEmpty(YarnDownloader.INSTANCE.getLatestMinecraftVersion(false))
                .flatMap(version -> Mono.justOrEmpty(YarnDownloader.INSTANCE.getIndexedVersions().get(version))
                    .map(List::getFirst)
                    .map(v -> EmbedCreateSpec.builder()
                            .title("Latest mappings for MC " + version)
                            .description("Version: " + v.build())
                            .addField("Full Version", "`" + v.version() + "`", true)
                            .addField("Gradle String", "`mappings '" + v.maven() + "'`", true)
                            .color(Color.of(CommandYarn.COLOR)))
                    .switchIfEmpty(ctx.error("No such version: " + version)))
                .flatMap(emb -> ctx.reply(emb.build()));
    }

    @Override
    public String getDescription(CommandContext ctx) {
        return "Lists the latest mappings version for the given MC version. If none is given, uses the guild default.";
    }

}
