package com.tterrag.k9.mappings.mcp;

import clojure.asm.Type;
import com.google.common.base.Strings;
import com.tterrag.k9.mappings.*;
import com.tterrag.k9.util.annotation.NonNull;
import com.tterrag.k9.util.annotation.Nullable;
import lombok.Getter;
import lombok.ToString;
import lombok.Value;
import lombok.experimental.NonFinal;

import java.util.EnumMap;
import java.util.Map;

public interface McpMapping extends IntermediateMapping, CommentedMapping {

    enum Side {
        CLIENT,
        SERVER,
        BOTH
    }

    Side getSide();
    
    /**
     * @return The mapping that "owns" this one. Currently only meaningful for parameters.
     */
    default Mapping getParent() { return this; }
    
    @Override
    default String formatMessage(String mcver) {
        StringBuilder builder = new StringBuilder();
        String mcp = getName();
        builder.append("\n");
        builder.append("**MC ").append(mcver).append(": ").append(getOwner() == null ? "" : getOwner() + ".").append(mcp == null ? getIntermediate().replace("_", "\\_") : mcp).append("**\n");
        builder.append("__Name__: `").append(getOriginal()).append("` => `").append(getIntermediate()).append(mcp == null ? "`\n" : "` => `" + getName() + "`\n");

        String comment = getComment();
        builder.append("__Comment__: `").append(comment.isEmpty() ? "None" : getComment()).append("`\n");

        Side side = getSide();
        builder.append("__Side__: `").append(side).append("`");

        if (getType() != MappingType.PARAM) {
            builder.append("\n__AT__: `public ").append(Strings.nullToEmpty(getOwner()).replace('/', '.'));
            String atName = getIntermediate();
            if (getType() == MappingType.CLASS) {
                atName = atName.replace('/', '.');
            } else {
                // If this is a class, then getOwner() is empty meaning we should only add a space if it isn't a class
                builder.append(' ');
            }
            builder.append(atName);
            String desc = getDesc();
            if (desc != null) {
                builder.append(desc);
            }
            if (getType() != MappingType.CLASS) {
                builder.append(" # ").append(getName() == null ? getIntermediate() : getName());
            }
            builder.append("`");
        }
        String type = getMemberClass();
        if (type != null) {
            builder.append("\n__Type__: `").append(type).append("`");
        }
        return builder.toString();
    }

    @Value
    @NonFinal
    class Impl implements McpMapping {

        private static final SignatureHelper sigHelper = new SignatureHelper();

        @ToString.Exclude
        transient MappingDatabase<? extends @NonNull McpMapping> db;

        @Getter(onMethod_ = {@Override})
        MappingType type;

        @Getter(onMethod_ = {@Override})
        String original, intermediate;

        @Getter(onMethod_ = {@Override})
        @Nullable
        String name;

        @Nullable
        String desc, owner;
        
        @Getter(onMethod_ = {@Override})
        boolean isStatic;

        @Getter(onMethod = @__({ @Override, @Nullable }))
        String comment;

        @Getter(onMethod_ = {@Override})
        Side side;
        
        @ToString.Exclude
        transient Map<NameType, String> mappedOwner = new EnumMap<>(NameType.class), mappedDesc = new EnumMap<>(NameType.class);
        
        @Override
        public @Nullable String getOwner() {
            return getOwner(NameType.NAME);
        }
        
        @Override
        public @Nullable String getOwner(NameType name) {
            return mappedOwner.computeIfAbsent(name, t -> owner == null ? null : sigHelper.mapType(t, owner, this, db).getInternalName());
        }
        
        private String mapType(NameType t, String type) {
            return sigHelper.mapType(t, Type.getType(type), this, db).getDescriptor();
        }
        
        @Override
        public @Nullable String getDesc() {
            return getDesc(NameType.NAME);
        }
        
        @Override
        public @Nullable String getDesc(NameType name) {
            return mappedDesc.computeIfAbsent(name, t -> desc == null ? null : desc.contains("(") ? sigHelper.mapSignature(t, desc, this, db) : mapType(t, desc));
        }
    }
}
