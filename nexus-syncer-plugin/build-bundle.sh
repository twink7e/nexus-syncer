#!/bin/bash
# build-bundle.sh - Build Nexus 2 plugin bundle
# 
# This script creates a complete plugin bundle for Nexus 2.14.x
# Compatible with Maven 3.0.5 and Java 1.8

set -e

PLUGIN_NAME="nexus-syncer-plugin"
VERSION="1.0.0-SNAPSHOT"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="${SCRIPT_DIR}"
BUNDLE_DIR="${PROJECT_DIR}/target/bundle/${PLUGIN_NAME}-${VERSION}"

echo "========================================="
echo "  Building Nexus 2 Plugin Bundle"
echo "========================================="

# Always run from plugin directory
cd "$PROJECT_DIR"

# Check Java version
if [[ -z "$JAVA_HOME" ]]; then
    export JAVA_HOME=$(/usr/libexec/java_home -v 1.8 2>/dev/null || echo "")
fi
if [[ -z "$JAVA_HOME" ]]; then
    echo "Error: Java 8 not found. Please install Java 8."
    exit 1
fi
echo "JAVA_HOME: $JAVA_HOME"

# Maven location (use Maven 3.0.5 if available)
if [[ -f "/tmp/apache-maven-3.0.5/bin/mvn" ]]; then
    MVN="/tmp/apache-maven-3.0.5/bin/mvn"
elif command -v mvn &> /dev/null; then
    MVN="mvn"
else
    echo "Error: Maven not found!"
    exit 1
fi
echo "Maven: $MVN"

# Maven settings
SETTINGS_ARGS=""
if [[ -f "/tmp/maven-settings.xml" ]]; then
    SETTINGS_ARGS="-s /tmp/maven-settings.xml"
fi

echo ""
echo "Step 1: Clean and compile..."
JAVA_HOME="$JAVA_HOME" $MVN clean package -Dmaven.test.skip=true -Denforcer.skip=true $SETTINGS_ARGS

echo ""
echo "Step 2: Copy dependencies..."
JAVA_HOME="$JAVA_HOME" $MVN dependency:copy-dependencies -DoutputDirectory=target/deps -DincludeScope=provided -Denforcer.skip=true $SETTINGS_ARGS

echo ""
echo "Step 3: Create bundle directory structure..."
rm -rf "${PROJECT_DIR}/target/bundle"
mkdir -p "${BUNDLE_DIR}/META-INF"
mkdir -p "${BUNDLE_DIR}/META-INF/nexus"

echo ""
echo "Step 4: Copy plugin JAR..."
cp "${PROJECT_DIR}/target/${PLUGIN_NAME}-${VERSION}.jar" "${BUNDLE_DIR}/"

echo ""
echo "Step 5: Copy runtime dependency JARs..."
# These are the JARs that must be bundled (not provided by Nexus)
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

for jar in "${RUNTIME_DEPS[@]}"; do
    if [[ -f "${PROJECT_DIR}/target/deps/${jar}" ]]; then
        cp "${PROJECT_DIR}/target/deps/${jar}" "${BUNDLE_DIR}/"
        echo "  Copied: ${jar}"
    else
        echo "  Warning: ${jar} not found!"
    fi
done

echo ""
echo "Step 6: Extract plugin.xml from JAR..."
unzip -j "${PROJECT_DIR}/target/${PLUGIN_NAME}-${VERSION}.jar" META-INF/nexus/plugin.xml -d "${BUNDLE_DIR}/META-INF/nexus"

echo ""
echo "Step 7: Create OSGI MANIFEST.MF..."
# Build Bundle-ClassPath from copied JARs
CLASSPATH="${PLUGIN_NAME}-${VERSION}.jar"
for jar in "${RUNTIME_DEPS[@]}"; do
    if [[ -f "${BUNDLE_DIR}/${jar}" ]]; then
        CLASSPATH="${CLASSPATH},${jar}"
    fi
done

cat > "${BUNDLE_DIR}/META-INF/MANIFEST.MF" << EOF
Manifest-Version: 1.0
Bundle-SymbolicName: com.taovip.nexus.${PLUGIN_NAME}
Bundle-Version: ${VERSION//-SNAPSHOT/.SNAPSHOT}
Bundle-ClassPath: ${CLASSPATH}
Require-Bundle: org.sonatype.nexus.plugin-api;resolution:=optional,org.sonatype.nexus.plugins.nexus-restlet1x-plugin;bundle-version=2.14.15
Bundle-ManifestVersion: 2
Export-Package: com.taovip.nexus.syncer,com.taovip.nexus.syncer.config,com.taovip.nexus.syncer.event,com.taovip.nexus.syncer.queue,com.taovip.nexus.syncer.sync,com.taovip.nexus.syncer.worker,com.taovip.nexus.syncer.monitor,com.taovip.nexus.syncer.maintenance,com.taovip.nexus.syncer.rest,com.taovip.nexus.syncer.model,com.taovip.nexus.syncer.storage

EOF

echo ""
echo "Step 8: Create bundle ZIP and TAR.GZ..."
cd "${PROJECT_DIR}/target/bundle"
zip -r "../${PLUGIN_NAME}-${VERSION}-bundle.zip" "${PLUGIN_NAME}-${VERSION}" > /dev/null
tar -czf "../${PLUGIN_NAME}-${VERSION}.tar.gz" "${PLUGIN_NAME}-${VERSION}"
cd - > /dev/null

echo ""
echo "========================================="
echo "  Bundle created successfully!"
echo "========================================="
echo ""
echo "Output:"
echo "  target/${PLUGIN_NAME}-${VERSION}-bundle.zip"
echo "  target/${PLUGIN_NAME}-${VERSION}.tar.gz"
echo ""
echo "Bundle contents:"
unzip -l "${PROJECT_DIR}/target/${PLUGIN_NAME}-${VERSION}-bundle.zip" | tail -15
echo ""
echo "To deploy:"
echo "  1. Upload: scp target/${PLUGIN_NAME}-${VERSION}-bundle.zip user@nexus-server:/tmp/"
echo "  2. Extract: unzip -o /tmp/${PLUGIN_NAME}-${VERSION}-bundle.zip -d /path/to/sonatype-work/plugin-repository/"
echo "  3. Restart: /path/to/nexus/bin/nexus restart"
