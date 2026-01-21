package com.taovip.nexus.syncer.storage;

import org.eclipse.sisu.EagerSingleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonatype.nexus.proxy.registry.RepositoryRegistry;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

@Singleton
@Named
@EagerSingleton
public class RepositoryRegistryHolder {

    private static final Logger log = LoggerFactory.getLogger(RepositoryRegistryHolder.class);

    private static volatile RepositoryRegistry repositoryRegistry;

    @Inject
    public RepositoryRegistryHolder(RepositoryRegistry repositoryRegistry) {
        RepositoryRegistryHolder.repositoryRegistry = repositoryRegistry;
        log.info("RepositoryRegistry available for syncer storage resolution");
    }

    public static RepositoryRegistry getRepositoryRegistry() {
        return repositoryRegistry;
    }
}
