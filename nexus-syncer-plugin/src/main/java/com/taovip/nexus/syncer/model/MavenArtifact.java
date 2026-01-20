package com.taovip.nexus.syncer.model;

import java.io.Serializable;

/**
 * Maven artifact information for sync
 */
public class MavenArtifact implements Serializable {
    private static final long serialVersionUID = 1L;
    
    private String groupId;
    private String artifactId;
    private String version;
    private String classifier;
    private String extension;
    private String repositoryId;
    private String path;
    private byte[] content;
    private byte[] pomContent;
    
    public MavenArtifact() {}
    
    private MavenArtifact(Builder builder) {
        this.groupId = builder.groupId;
        this.artifactId = builder.artifactId;
        this.version = builder.version;
        this.classifier = builder.classifier;
        this.extension = builder.extension;
        this.repositoryId = builder.repositoryId;
        this.path = builder.path;
        this.content = builder.content;
        this.pomContent = builder.pomContent;
    }
    
    public static Builder builder() {
        return new Builder();
    }
    
    /**
     * Generate filename for the artifact
     */
    public String getFilename() {
        StringBuilder sb = new StringBuilder();
        sb.append(artifactId).append("-").append(version);
        if (classifier != null && !classifier.isEmpty()) {
            sb.append("-").append(classifier);
        }
        sb.append(".").append(extension != null ? extension : "jar");
        return sb.toString();
    }
    
    /**
     * Generate POM filename
     */
    public String getPomFilename() {
        return artifactId + "-" + version + ".pom";
    }
    
    /**
     * Parse GAV from repository path
     * Example: /com/example/my-lib/1.0/my-lib-1.0.jar
     */
    public static MavenArtifact fromPath(String repositoryId, String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        
        // Remove leading slash
        String cleanPath = path.startsWith("/") ? path.substring(1) : path;
        String[] parts = cleanPath.split("/");
        
        if (parts.length < 4) {
            return null;
        }
        
        // Last part is filename
        String filename = parts[parts.length - 1];
        // Second to last is version
        String version = parts[parts.length - 2];
        // Third to last is artifactId
        String artifactId = parts[parts.length - 3];
        // Rest is groupId
        StringBuilder groupId = new StringBuilder();
        for (int i = 0; i < parts.length - 3; i++) {
            if (i > 0) groupId.append(".");
            groupId.append(parts[i]);
        }
        
        // Parse extension and classifier from filename
        String extension = "jar";
        String classifier = null;
        
        if (filename.endsWith(".pom")) {
            extension = "pom";
        } else if (filename.endsWith(".jar")) {
            extension = "jar";
            // Check for classifier (e.g., my-lib-1.0-sources.jar)
            String prefix = artifactId + "-" + version + "-";
            if (filename.startsWith(prefix)) {
                classifier = filename.substring(prefix.length(), filename.length() - 4);
            }
        } else {
            int lastDot = filename.lastIndexOf('.');
            if (lastDot > 0) {
                extension = filename.substring(lastDot + 1);
            }
        }
        
        return MavenArtifact.builder()
                .repositoryId(repositoryId)
                .path(path)
                .groupId(groupId.toString())
                .artifactId(artifactId)
                .version(version)
                .classifier(classifier)
                .extension(extension)
                .build();
    }
    
    // Getters and Setters
    public String getGroupId() { return groupId; }
    public void setGroupId(String groupId) { this.groupId = groupId; }
    
    public String getArtifactId() { return artifactId; }
    public void setArtifactId(String artifactId) { this.artifactId = artifactId; }
    
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    
    public String getClassifier() { return classifier; }
    public void setClassifier(String classifier) { this.classifier = classifier; }
    
    public String getExtension() { return extension; }
    public void setExtension(String extension) { this.extension = extension; }
    
    public String getRepositoryId() { return repositoryId; }
    public void setRepositoryId(String repositoryId) { this.repositoryId = repositoryId; }
    
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    
    public byte[] getContent() { return content; }
    public void setContent(byte[] content) { this.content = content; }
    
    public byte[] getPomContent() { return pomContent; }
    public void setPomContent(byte[] pomContent) { this.pomContent = pomContent; }
    
    @Override
    public String toString() {
        return "MavenArtifact{" +
                "groupId='" + groupId + '\'' +
                ", artifactId='" + artifactId + '\'' +
                ", version='" + version + '\'' +
                ", classifier='" + classifier + '\'' +
                ", extension='" + extension + '\'' +
                '}';
    }
    
    public static class Builder {
        private String groupId;
        private String artifactId;
        private String version;
        private String classifier;
        private String extension;
        private String repositoryId;
        private String path;
        private byte[] content;
        private byte[] pomContent;
        
        public Builder groupId(String groupId) { this.groupId = groupId; return this; }
        public Builder artifactId(String artifactId) { this.artifactId = artifactId; return this; }
        public Builder version(String version) { this.version = version; return this; }
        public Builder classifier(String classifier) { this.classifier = classifier; return this; }
        public Builder extension(String extension) { this.extension = extension; return this; }
        public Builder repositoryId(String repositoryId) { this.repositoryId = repositoryId; return this; }
        public Builder path(String path) { this.path = path; return this; }
        public Builder content(byte[] content) { this.content = content; return this; }
        public Builder pomContent(byte[] pomContent) { this.pomContent = pomContent; return this; }
        
        public MavenArtifact build() {
            return new MavenArtifact(this);
        }
    }
}
