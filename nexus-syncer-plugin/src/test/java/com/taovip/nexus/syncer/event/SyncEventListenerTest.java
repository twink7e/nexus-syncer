package com.taovip.nexus.syncer.event;

import com.taovip.nexus.syncer.config.SyncerConfig;
import com.taovip.nexus.syncer.model.SyncTask;
import com.taovip.nexus.syncer.queue.TaskQueue;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.sonatype.nexus.proxy.events.RepositoryItemEventStore;
import org.sonatype.nexus.proxy.item.StorageItem;
import org.sonatype.nexus.proxy.maven.MavenRepository;
import org.sonatype.nexus.proxy.RequestContext;
import org.sonatype.nexus.proxy.repository.HostedRepository;

import java.util.Arrays;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for SyncEventListener
 */
public class SyncEventListenerTest {

    @Mock
    private TaskQueue taskQueue;

    private SyncerConfig config;
    private SyncEventListener listener;
    private AutoCloseable mocks;

    @Before
    public void setUp() {
        mocks = MockitoAnnotations.openMocks(this);

        config = new SyncerConfig();
        SyncerConfig.SourceConfig source = new SyncerConfig.SourceConfig();
        source.setRepositories(Arrays.asList("releases", "snapshots", "thirdparty"));
        config.setSource(source);

        listener = new SyncEventListener(taskQueue, config);
    }

    @After
    public void tearDown() throws Exception {
        if (mocks != null) {
            mocks.close();
        }
    }

    @Test
    public void testOnArtifactStoredQueuesTask() {
        // Given
        String repoId = "releases";
        String path = "/com/example/test/1.0/test-1.0.jar";

        // When
        fireEvent(repoId, path);

        // Then
        ArgumentCaptor<SyncTask> captor = ArgumentCaptor.forClass(SyncTask.class);
        verify(taskQueue).enqueue(captor.capture());

        SyncTask task = captor.getValue();
        assertEquals(repoId, task.getRepositoryId());
        assertEquals(path, task.getPath());
        assertEquals(0, task.getRetryCount());
        assertEquals(SyncTask.STATUS_PENDING, task.getStatus());
    }

    @Test
    public void testOnArtifactStoredPomFile() {
        // Given
        String repoId = "releases";
        String path = "/com/example/test/1.0/test-1.0.pom";

        // When
        fireEvent(repoId, path);

        // Then - POM files should also be queued
        verify(taskQueue).enqueue(any(SyncTask.class));
    }

    @Test
    public void testOnArtifactStoredWarFile() {
        // Given
        String repoId = "releases";
        String path = "/com/example/app/2.0/app-2.0.war";

        // When
        fireEvent(repoId, path);

        // Then
        verify(taskQueue).enqueue(any(SyncTask.class));
    }

    @Test
    public void testSkipsNonMonitoredRepository() {
        // Given - repository not in monitored list
        String repoId = "internal-only";
        String path = "/com/example/test/1.0/test-1.0.jar";

        // When
        fireEvent(repoId, path);

        // Then - should not enqueue
        verify(taskQueue, never()).enqueue(any());
    }

    @Test
    public void testSkipsMavenMetadata() {
        // Given
        String repoId = "releases";
        String path = "/com/example/test/maven-metadata.xml";

        // When
        fireEvent(repoId, path);

        // Then - should not enqueue metadata files
        verify(taskQueue, never()).enqueue(any());
    }

    @Test
    public void testSkipsChecksumFiles() {
        // Given
        String repoId = "releases";

        // When - test various checksum extensions
        fireEvent(repoId, "/com/example/test/1.0/test-1.0.jar.md5");
        fireEvent(repoId, "/com/example/test/1.0/test-1.0.jar.sha1");
        fireEvent(repoId, "/com/example/test/1.0/test-1.0.jar.sha256");

        // Then - should not enqueue any checksum files
        verify(taskQueue, never()).enqueue(any());
    }

    @Test
    public void testSnapshotRepository() {
        // Given
        String repoId = "snapshots";
        String path = "/com/example/test/1.0-SNAPSHOT/test-1.0-20240116.123456-1.jar";

        // When
        fireEvent(repoId, path);

        // Then
        verify(taskQueue).enqueue(any(SyncTask.class));
    }

    @Test
    public void testSourcesAndJavadocJars() {
        // Given
        String repoId = "releases";

        // When
        fireEvent(repoId, "/com/example/test/1.0/test-1.0-sources.jar");
        fireEvent(repoId, "/com/example/test/1.0/test-1.0-javadoc.jar");

        // Then - should enqueue both
        verify(taskQueue, times(2)).enqueue(any(SyncTask.class));
    }

    @Test
    public void testMultipleArtifacts() {
        // Given
        String repoId = "releases";

        // When - store multiple artifacts
        fireEvent(repoId, "/com/example/a/1.0/a-1.0.jar");
        fireEvent(repoId, "/com/example/b/1.0/b-1.0.jar");
        fireEvent(repoId, "/com/example/c/1.0/c-1.0.jar");

        // Then
        verify(taskQueue, times(3)).enqueue(any(SyncTask.class));
    }

    @Test
    public void testThirdpartyRepository() {
        // Given
        String repoId = "thirdparty";
        String path = "/org/external/lib/3.0/lib-3.0.jar";

        // When
        fireEvent(repoId, path);

        // Then
        ArgumentCaptor<SyncTask> captor = ArgumentCaptor.forClass(SyncTask.class);
        verify(taskQueue).enqueue(captor.capture());
        assertEquals("thirdparty", captor.getValue().getRepositoryId());
    }

    private void fireEvent(String repoId, String path) {
        listener.onArtifactStored(buildEvent(repoId, path));
    }

    private RepositoryItemEventStore buildEvent(String repoId, String path) {
        StorageItem item = mock(StorageItem.class);
        when(item.getPath()).thenReturn(path);
        when(item.getItemContext()).thenReturn(new RequestContext());

        HostedRepository repo = mock(HostedRepository.class, withSettings().extraInterfaces(MavenRepository.class));
        when(repo.getId()).thenReturn(repoId);

        return new RepositoryItemEventStore(repo, item) {};
    }
}
