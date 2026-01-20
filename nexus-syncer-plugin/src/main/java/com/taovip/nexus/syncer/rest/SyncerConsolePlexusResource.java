package com.taovip.nexus.syncer.rest;

import org.codehaus.plexus.component.annotations.Component;
import org.restlet.Context;
import org.restlet.data.MediaType;
import org.restlet.data.Request;
import org.restlet.data.Response;
import org.restlet.resource.ResourceException;
import org.restlet.resource.Variant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonatype.plexus.rest.resource.AbstractPlexusResource;
import org.sonatype.plexus.rest.resource.PathProtectionDescriptor;
import org.sonatype.plexus.rest.resource.PlexusResource;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

/**
 * Plexus REST Resource for Syncer Console Page.
 * 
 * Available at: GET /nexus/service/local/syncer/console
 */
@Component(role = PlexusResource.class, hint = "syncerConsole")
public class SyncerConsolePlexusResource extends AbstractPlexusResource {

    private static final Logger log = LoggerFactory.getLogger(SyncerConsolePlexusResource.class);
    
    public static final String RESOURCE_URI = "/syncer/console";
    
    public SyncerConsolePlexusResource() {
        setModifiable(false);
    }
    
    @Override
    public String getResourceUri() {
        return RESOURCE_URI;
    }
    
    @Override
    public PathProtectionDescriptor getResourceProtection() {
        return new PathProtectionDescriptor(RESOURCE_URI, "authcBasic");
    }
    
    @Override
    public Object getPayloadInstance() {
        return null;
    }
    
    @Override
    public Object get(Context context, Request request, Response response, Variant variant) 
            throws ResourceException {
        log.debug("Serving syncer console page");
        
        try {
            // Load console.html from classpath
            InputStream is = getClass().getClassLoader().getResourceAsStream("console.html");
            if (is == null) {
                response.setEntity("Console page not found", MediaType.TEXT_PLAIN);
                return "Console page not found";
            }
            
            String html;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                html = reader.lines().collect(Collectors.joining("\n"));
            }
            
            response.setEntity(html, MediaType.TEXT_HTML);
            return html;
            
        } catch (Exception e) {
            log.error("Error serving console page", e);
            String error = "Error loading console: " + e.getMessage();
            response.setEntity(error, MediaType.TEXT_PLAIN);
            return error;
        }
    }
}
