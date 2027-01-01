package com.tterrag.k9.mappings.srg;

import com.tterrag.k9.mappings.MappingDatabase;
import com.tterrag.k9.mappings.MappingType;
import com.tterrag.k9.mappings.NameType;
import com.tterrag.k9.mappings.SignatureHelper;
import com.tterrag.k9.mappings.mcp.IntermediateMapping;
import com.tterrag.k9.util.annotation.Nullable;
import lombok.*;
import lombok.experimental.NonFinal;
import org.jspecify.annotations.NonNull;

@Value
@NonFinal
@RequiredArgsConstructor
public class SrgMapping implements IntermediateMapping {
    
    private static final SignatureHelper sigHelper = new SignatureHelper();
    
    transient MappingDatabase<? extends SrgMapping> db;
    
    @Getter(onMethod_ = {@Override})
    MappingType type;
    
    @Getter(onMethod_ = {@Override})
    String original;
    
    @Getter(onMethod_ = {@Override})
    String intermediate;
    
    @Nullable String originalDesc;
    
    @EqualsAndHashCode.Exclude
    @Nullable String intermediateDesc;
    
    @Getter(onMethod_ = {@Override})
    String owner;
    
    @Getter(onMethod_ = {@Override})
    @Setter // Temporary, used for tsrgv2 parsing
    @NonFinal
    boolean isStatic;

    transient volatile @NonFinal String originalOwner;
    
    @Override
    public @Nullable String getOwner(NameType name) {
        if (name == NameType.ORIGINAL) {
            if (originalOwner == null) {
                originalOwner = sigHelper.mapType(NameType.ORIGINAL, getOwner(), this, db).getInternalName();
            }
            return originalOwner;
        }
        return getOwner();
    }
    
    @Override
    public @Nullable String getDesc() { return getIntermediateDesc(); }
    
    @Override
    public @Nullable String getDesc(NameType name) {
        return switch (name) {
            case INTERMEDIATE -> getDesc();
            case ORIGINAL -> originalDesc;
            default -> throw new IllegalArgumentException("Invalid name type");
        };
    }
    
    @Override
    @NonNull
    public String formatMessage(@NonNull String mcver) {
        return "";
    }
}
