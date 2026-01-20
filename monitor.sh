#!/bin/bash
# Monitor Nexus Syncer Queue Status
# Usage: ./monitor.sh [interval_seconds]

DB_PATH="${1:-/path/to/syncer-queue.db}"
INTERVAL="${2:-5}"

if [ ! -f "$DB_PATH" ]; then
    echo "Usage: $0 <db_path> [interval_seconds]"
    echo "Example: $0 /opt/nexus/sonatype-work/syncer-queue.db 5"
    exit 1
fi

echo "Monitoring Nexus Syncer Queue: $DB_PATH"
echo "Refresh interval: ${INTERVAL}s"
echo "Press Ctrl+C to stop"
echo ""

while true; do
    clear
    echo "=========================================="
    echo "  Nexus Syncer Queue Monitor"
    echo "  $(date '+%Y-%m-%d %H:%M:%S')"
    echo "=========================================="
    echo ""
    
    # Get queue stats
    PENDING=$(sqlite3 "$DB_PATH" "SELECT COUNT(*) FROM sync_queue WHERE status='pending'")
    PROCESSING=$(sqlite3 "$DB_PATH" "SELECT COUNT(*) FROM sync_queue WHERE status='processing'")
    DLQ=$(sqlite3 "$DB_PATH" "SELECT COUNT(*) FROM dlq")
    TOTAL=$(sqlite3 "$DB_PATH" "SELECT COUNT(*) FROM sync_queue")
    
    echo "Queue Status:"
    echo "  Pending:    $PENDING"
    echo "  Processing: $PROCESSING"
    echo "  DLQ:        $DLQ"
    echo "  Total:      $TOTAL"
    echo ""
    
    # Get recent tasks
    echo "Recent Pending Tasks (first 5):"
    sqlite3 -header -column "$DB_PATH" "
        SELECT 
            id,
            repository_id as repo,
            substr(path, -40) as path,
            retry_count as retries,
            datetime(created_at) as created
        FROM sync_queue 
        WHERE status='pending'
        ORDER BY timestamp ASC
        LIMIT 5
    " 2>/dev/null
    echo ""
    
    # Processing tasks
    if [ "$PROCESSING" -gt 0 ]; then
        echo "Currently Processing:"
        sqlite3 -header -column "$DB_PATH" "
            SELECT 
                id,
                repository_id as repo,
                substr(path, -40) as path
            FROM sync_queue 
            WHERE status='processing'
        " 2>/dev/null
        echo ""
    fi
    
    # DLQ tasks
    if [ "$DLQ" -gt 0 ]; then
        echo "Dead Letter Queue (last 3):"
        sqlite3 -header -column "$DB_PATH" "
            SELECT 
                id,
                repository_id as repo,
                substr(path, -40) as path,
                substr(error_message, 1, 30) as error
            FROM dlq 
            ORDER BY created_at DESC
            LIMIT 3
        " 2>/dev/null
        echo ""
    fi
    
    # Throughput estimation
    COMPLETED_LAST_MIN=$(sqlite3 "$DB_PATH" "
        SELECT COUNT(*) FROM sync_queue 
        WHERE status='completed' 
        AND updated_at > datetime('now', '-1 minute')
    " 2>/dev/null || echo "0")
    
    echo "----------------------------------------"
    echo "  Throughput: ~$COMPLETED_LAST_MIN items/min"
    echo "----------------------------------------"
    
    sleep "$INTERVAL"
done
