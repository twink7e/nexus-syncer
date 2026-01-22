#!/bin/bash
# deploy-plugin.sh - Build and deploy Nexus Syncer plugin with all dependencies
#
# This script handles the complete build and deployment process, avoiding
# common pitfalls discovered during E2E testing.
#
# Usage: ./scripts/deploy-plugin.sh [--no-restart] [--skip-build]

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "$SCRIPT_DIR")"
PLUGIN_DIR="$PROJECT_ROOT/nexus-syncer-plugin"
PLUGIN_NAME="nexus-syncer-plugin"
VERSION="1.0.0-SNAPSHOT"
CONTAINER_NAME="nexus2-source"
PLUGIN_REPO="/opt/sonatype/nexus/nexus/WEB-INF/plugin-repository"
NEXUS2_STATUS_URL="${NEXUS2_STATUS_URL:-http://localhost:8181/nexus/service/local/syncer/status}"

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m' # No Color

echo_step() { echo -e "${GREEN}[STEP]${NC} $1"; }
echo_warn() { echo -e "${YELLOW}[WARN]${NC} $1"; }
echo_error() { echo -e "${RED}[ERROR]${NC} $1"; }
echo_success() { echo -e "${GREEN}[SUCCESS]${NC} $1"; }

# Parse arguments
SKIP_BUILD=false
NO_RESTART=false
for arg in "$@"; do
    case $arg in
        --skip-build) SKIP_BUILD=true ;;
        --no-restart) NO_RESTART=true ;;
    esac
done

echo "========================================="
echo "  Nexus Syncer Plugin Deployment"
echo "========================================="
echo ""

# Check Java version
echo_step "Checking Java version..."
if [[ -z "$JAVA_HOME" ]]; then
    export JAVA_HOME=$(/usr/libexec/java_home -v 1.8 2>/dev/null || echo "")
fi
if [[ -z "$JAVA_HOME" ]]; then
    echo_error "Java 8 not found. Please install Java 8."
    exit 1
fi
JAVA_VERSION=$($JAVA_HOME/bin/java -version 2>&1 | head -1)
echo "  Using: $JAVA_VERSION"

# Check Maven
echo_step "Checking Maven..."
if [[ -f "/tmp/apache-maven-3.0.5/bin/mvn" ]]; then
    MVN="/tmp/apache-maven-3.0.5/bin/mvn"
elif command -v mvn &> /dev/null; then
    MVN="mvn"
else
    echo_error "Maven not found!"
    exit 1
fi
echo "  Using: $MVN"

# Maven settings
SETTINGS_ARGS=""
if [[ -f "/tmp/maven-settings.xml" ]]; then
    SETTINGS_ARGS="-s /tmp/maven-settings.xml"
fi

# Check container
echo_step "Checking Docker container..."
if ! docker ps --filter "name=$CONTAINER_NAME" --format "{{.Status}}" | grep -q "Up"; then
    echo_error "Container '$CONTAINER_NAME' is not running!"
    exit 1
fi
echo "  Container is running"

cd "$PLUGIN_DIR"

# Build
if [[ "$SKIP_BUILD" != "true" ]]; then
    echo ""
    echo_step "Building plugin..."
    $MVN clean package -Dmaven.test.skip=true -Denforcer.skip=true $SETTINGS_ARGS -q
    if [[ $? -ne 0 ]]; then
        echo_error "Build failed!"
        exit 1
    fi
    echo "  JAR built: target/${PLUGIN_NAME}-${VERSION}.jar"
    
    echo_step "Downloading dependencies..."
    $MVN dependency:copy-dependencies -DoutputDirectory=target/deps -DincludeScope=provided $SETTINGS_ARGS -q
    echo "  Dependencies downloaded to target/deps/"
fi

# Create bundle structure
echo ""
echo_step "Creating bundle structure..."
BUNDLE_DIR="target/bundle/${PLUGIN_NAME}-${VERSION}"
rm -rf target/bundle
mkdir -p "$BUNDLE_DIR/META-INF/nexus"
mkdir -p "$BUNDLE_DIR/dependencies"

# Copy main JAR
cp "target/${PLUGIN_NAME}-${VERSION}.jar" "$BUNDLE_DIR/"
echo "  Copied main JAR"

# Extract plugin.xml
unzip -j "target/${PLUGIN_NAME}-${VERSION}.jar" META-INF/nexus/plugin.xml -d "$BUNDLE_DIR/" 2>/dev/null
mv "$BUNDLE_DIR/plugin.xml" "$BUNDLE_DIR/META-INF/nexus/"
echo "  Extracted plugin.xml to META-INF/nexus/"

# Copy runtime dependencies
echo_step "Copying runtime dependencies..."
RUNTIME_DEPS=(
    "sqlite-jdbc-3.36.0.3.jar"
    "snakeyaml-1.29.jar"
    "jersey-client-1.19.jar"
    "jersey-core-1.19.jar"
    "httpmime-4.5.13.jar"
    "httpclient-4.5.13.jar"
    "httpcore-4.3.3.jar"
    "commons-codec-1.8.jar"
)

for dep in "${RUNTIME_DEPS[@]}"; do
    if [[ -f "target/deps/$dep" ]]; then
        cp "target/deps/$dep" "$BUNDLE_DIR/"
        echo "  ✓ $dep"
    else
        echo_warn "$dep not found"
    fi
done

# Create MANIFEST.MF
echo_step "Creating MANIFEST.MF..."
# Build classpath from JARs in bundle
CLASSPATH="${PLUGIN_NAME}-${VERSION}.jar"
for jar in "$BUNDLE_DIR"/*.jar; do
    jarname=$(basename "$jar")
    if [[ "$jarname" != "${PLUGIN_NAME}-${VERSION}.jar" ]]; then
        CLASSPATH="${CLASSPATH},${jarname}"
    fi
done

cat > "$BUNDLE_DIR/META-INF/MANIFEST.MF" << EOF
Manifest-Version: 1.0
Bundle-SymbolicName: com.taovip.nexus.${PLUGIN_NAME}
Bundle-Version: ${VERSION//-SNAPSHOT/.SNAPSHOT}
Bundle-ClassPath: ${CLASSPATH}
Require-Bundle: org.sonatype.nexus.plugin-api;resolution:=optional,org.sonatype.nexus.plugins.nexus-restlet1x-plugin;bundle-version=2.14.15
Bundle-ManifestVersion: 2
Export-Package: com.taovip.nexus.syncer,com.taovip.nexus.syncer.config,com.taovip.nexus.syncer.event,com.taovip.nexus.syncer.queue,com.taovip.nexus.syncer.sync,com.taovip.nexus.syncer.worker,com.taovip.nexus.syncer.monitor,com.taovip.nexus.syncer.maintenance,com.taovip.nexus.syncer.rest,com.taovip.nexus.syncer.model,com.taovip.nexus.syncer.storage

EOF
echo "  Bundle-ClassPath: $CLASSPATH"

# Show bundle contents
echo ""
echo_step "Bundle contents:"
ls -lh "$BUNDLE_DIR" | tail -n +2 | awk '{print "  " $9 " (" $5 ")"}'
BUNDLE_SIZE=$(du -sh "$BUNDLE_DIR" | cut -f1)
echo "  Total: $BUNDLE_SIZE"

# Deploy to container
echo ""
echo_step "Deploying to container..."

# Step 1: Remove old plugin (must use root)
echo "  Removing old plugin..."
docker exec -u root "$CONTAINER_NAME" rm -rf "$PLUGIN_REPO/${PLUGIN_NAME}-${VERSION}" 2>/dev/null || true

# Step 2: Copy new bundle
echo "  Copying new bundle..."
docker cp "$BUNDLE_DIR" "$CONTAINER_NAME:$PLUGIN_REPO/"
COPY_SIZE=$(docker exec "$CONTAINER_NAME" du -sh "$PLUGIN_REPO/${PLUGIN_NAME}-${VERSION}" | cut -f1)
echo "  Deployed: $COPY_SIZE"

# Step 3: Verify MD5
echo_step "Verifying deployment..."
LOCAL_MD5=$(md5 -q "$BUNDLE_DIR/${PLUGIN_NAME}-${VERSION}.jar")
REMOTE_MD5=$(docker exec "$CONTAINER_NAME" md5sum "$PLUGIN_REPO/${PLUGIN_NAME}-${VERSION}/${PLUGIN_NAME}-${VERSION}.jar" | cut -d' ' -f1)

if [[ "$LOCAL_MD5" == "$REMOTE_MD5" ]]; then
    echo "  ✓ MD5 verified: $LOCAL_MD5"
else
    echo_error "MD5 mismatch!"
    echo "  Local:  $LOCAL_MD5"
    echo "  Remote: $REMOTE_MD5"
    exit 1
fi

# Step 4: Clear Felix cache
echo_step "Clearing Felix cache..."
docker exec -u root "$CONTAINER_NAME" rm -rf /sonatype-work/felix-cache
echo "  ✓ Cache cleared"

# Step 5: Optionally clear queue data
read -p "  Clear queue data for fresh test? (y/N) " -n 1 -r
echo
if [[ $REPLY =~ ^[Yy]$ ]]; then
    docker exec "$CONTAINER_NAME" rm -rf /sonatype-work/syncer
    echo "  ✓ Queue data cleared"
fi

# Step 6: Restart
if [[ "$NO_RESTART" != "true" ]]; then
    echo ""
    echo_step "Restarting Nexus..."
    docker restart "$CONTAINER_NAME" > /dev/null
    echo "  Container restarting..."
    
    echo_step "Waiting for Nexus to start (60 seconds)..."
    sleep 60
    
    # Verify plugin loaded
    echo_step "Verifying plugin activation..."
    if docker logs "$CONTAINER_NAME" --since 2m 2>&1 | grep -q "syncer-plugin.*was successful"; then
        echo "  ✓ Plugin activated successfully!"
    else
        echo_warn "Plugin activation not confirmed. Check logs:"
        echo "  docker logs $CONTAINER_NAME 2>&1 | grep -E 'syncer|FAILED'"
    fi
    
    # Test Status API
    echo_step "Testing Status API..."
    STATUS_AUTH=()
    if [[ -n "${NEXUS2_USER:-}" && -n "${NEXUS2_PASSWORD:-}" ]]; then
        STATUS_AUTH=(-u "${NEXUS2_USER}:${NEXUS2_PASSWORD}")
    fi
    STATUS=$(curl -s "${STATUS_AUTH[@]}" "$NEXUS2_STATUS_URL" 2>&1)
    if echo "$STATUS" | grep -q "pending"; then
        echo "  ✓ Status API responding correctly"
    else
        echo_warn "Status API may not be working. Response:"
        echo "$STATUS" | head -5
    fi
else
    echo ""
    echo_warn "Skipped restart. Remember to restart manually:"
    echo "  docker restart $CONTAINER_NAME"
fi

echo ""
echo "========================================="
echo_success "Deployment complete!"
echo "========================================="
echo ""
echo "Next steps:"
echo "  1. Run integration test: ./integration-test.sh"
echo "  2. Monitor status: watch -n 2 'curl -s -u <user>:<password> ${NEXUS2_STATUS_URL}'"
echo "  3. View logs: docker logs $CONTAINER_NAME --since 2m 2>&1 | grep -E '\>\>\>'"
