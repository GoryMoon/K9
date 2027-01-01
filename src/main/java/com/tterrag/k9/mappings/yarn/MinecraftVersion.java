package com.tterrag.k9.mappings.yarn;

import com.google.common.net.UrlEscapers;

public record MinecraftVersion(String version, boolean stable) {

    public String getVersionEncoded() {
        return UrlEscapers.urlFragmentEscaper().escape(version());
    }
}
