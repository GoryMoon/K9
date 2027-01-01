package com.tterrag.k9.util;

import discord4j.core.spec.EmbedCreateSpec;
import discord4j.rest.util.Color;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

@Builder(builderClassName = "EmbedBuilder")
@Getter
public class EmbedCreator implements Supplier<EmbedCreateSpec.Builder> {
    
    public static class EmbedBuilder {
        
        public EmbedBuilder field(String title, String description, boolean inline) {
            if (this.fields == null) {
                this.fields = new ArrayList<>();
            }
            this.fields.add(new EmbedField(title, description, inline));
            return this;
        }
        
        public EmbedBuilder color(int red, int green, int blue) {
            return color((red << 16) | (green << 8) | blue);
        }
        
        public EmbedBuilder color(int color) {
            this.color = color;
            return this;
        }

        public int getFieldCount() {
            return this.fields.size();
        }
    }

    private record EmbedField(String title, String description, boolean inline) {

    }
    
    private final String title;
    private final String description;
    private final String image;
    private final String url;
    private final String thumbnail;
    
    private final String authorName, authorUrl, authorIcon;
    private final String footerText, footerIcon;
    
    private final Integer color;
    private final Instant timestamp;
    
    private final List<EmbedField> fields;

    @Override
    public EmbedCreateSpec.Builder get() {
        EmbedCreateSpec.Builder builder = EmbedCreateSpec.builder();
        if (title != null) {
            builder.title(title);
        }
        if (description != null) {
            builder.description(description);
        }
        if (image != null) {
            builder.image(image);
        }
        if (url != null) {
            builder.url(url);
        }
        if (thumbnail != null) {
            builder.thumbnail(thumbnail);
        }
        if (authorName != null) {
            builder.author(authorName, authorUrl, authorIcon);
        }
        if (footerText != null) {
            builder.footer(footerText, footerIcon);
        }
        if (color != null) {
            builder.color(Color.of(color));
        }
        if (timestamp != null) {
            builder.timestamp(timestamp);
        }
        if (fields != null) {
            fields.forEach(f -> builder.addField(f.title, f.description, f.inline));
        }

        return builder;
    }
}
