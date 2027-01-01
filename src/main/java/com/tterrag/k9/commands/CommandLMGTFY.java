package com.tterrag.k9.commands;

import com.tterrag.k9.commands.api.*;
import reactor.core.publisher.Mono;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

@Command
public class CommandLMGTFY extends CommandBase {
    
    private static final Flag FLAG_IE = new SimpleFlag('e', "internet-explain", "Enable internet explainer mode.", false);
    
    private static final Argument<String> ARG_QUERY = new SentenceArgument("query", "The query to google.", true);

    public CommandLMGTFY() {
        super("lmgtfy", false);
    }
    
    @Override
    public Mono<?> process(CommandContext ctx) {
        int iie = ctx.getFlags().containsKey(FLAG_IE) ? 1 : 0;
        StringBuilder url = new StringBuilder("<http://lmgtfy.com/?iie=").append(iie).append("&q=");
        String arg = ctx.getArg(ARG_QUERY);
        return Mono.defer(() -> ctx.reply(url.append(URLEncoder.encode(arg, StandardCharsets.UTF_8)).append(">").toString()));
    }
    
    @Override
    public String getDescription(CommandContext ctx) {
        return "Google something for someone.";
    }
}
