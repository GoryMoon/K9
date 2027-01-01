package com.tterrag.k9.mappings.yarn;

public record MappingsVersion(MinecraftVersion gameVersion, String separator, int build, String maven, String version) {

    public String getMavenUrl(String base, String classifier, String ext) {
        String[] maven = maven().split(":");
        return base + maven[0].replace(".", "/") + "/" + maven[1] + "/" + maven[2] + "/yarn-" + maven[2] + "-" + classifier + "." + ext;
    }
}
