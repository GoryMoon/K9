package com.tterrag.k9.mappings;

import com.tterrag.k9.util.annotation.Nullable;
import lombok.RequiredArgsConstructor;

import java.util.function.Function;

@RequiredArgsConstructor
public enum NameType {
    ORIGINAL(Mapping::getOriginal),
    INTERMEDIATE(Mapping::getIntermediate),
    NAME(Mapping::getName);
    
    private final Function<Mapping, String> getter;
    
    public @Nullable String get(Mapping mapping) {
        return getter.apply(mapping);
    }
}