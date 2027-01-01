package com.tterrag.k9.util;

import com.tterrag.k9.util.annotation.Nullable;
import discord4j.core.object.entity.Message;
import discord4j.core.object.entity.channel.MessageChannel;
import discord4j.core.spec.EmbedCreateSpec;
import discord4j.core.spec.MessageCreateFields;
import discord4j.core.spec.MessageCreateSpec;
import discord4j.core.spec.MessageEditSpec;
import discord4j.discordjson.possible.Possible;
import discord4j.rest.util.AllowedMentions;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.With;
import reactor.core.publisher.Mono;

import java.io.InputStream;

@With
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Getter
public class BakedMessage {

    @Nullable
    private final String content;
    @javax.annotation.Nullable
    private final EmbedCreateSpec.Builder embed;
    @Nullable
    private final InputStream file;
    private final String fileName;
    private final boolean tts;

    public BakedMessage() {
        this(null, null, null, "", false);
    }

    public Mono<Message> send(MessageChannel channel) {
        var builder = MessageCreateSpec.builder().
                allowedMentions(AllowedMentions.builder().build())
                .content(Possible.ofNullable(content))
                .tts(tts);

        if (embed != null) {
            builder.embeds(embed.build());
        }

        if (file != null) {
            builder.addFile(MessageCreateFields.File.of(fileName == null ? "unknown.png" : fileName, file));
        }

        return channel.createMessage(builder.build());
    }

    public Mono<Message> update(Message message) {
        return message.edit(MessageEditSpec.builder()
                .contentOrNull(content)
                .embedsOrNull(embed != null ? embed.build() : null)
                .build());
    }
}
