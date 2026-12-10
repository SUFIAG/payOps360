#!/usr/bin/env bash
# Database disaster-recovery drill and point-in-time restore helper.
#   dr-drill.sh <env> drill               restore the latest snapshot to a scratch instance, check it, delete it
#   dr-drill.sh <env> restore <iso-time>  point-in-time restore to a new instance (kept; you switch to it)
set -euo pipefail

ENV="${1:?usage: dr-drill.sh <env> drill|restore [iso-time]}"
MODE="${2:?usage: dr-drill.sh <env> drill|restore [iso-time]}"
SOURCE="payops360-${ENV}"
STAMP="$(date -u +%Y%m%d%H%M)"
SCRATCH="${SOURCE}-dr-${STAMP}"
START="$(date +%s)"

subnet_group="$(aws rds describe-db-instances --db-instance-identifier "$SOURCE" \
  --query 'DBInstances[0].DBSubnetGroup.DBSubnetGroupName' --output text)"
sg="$(aws rds describe-db-instances --db-instance-identifier "$SOURCE" \
  --query 'DBInstances[0].VpcSecurityGroups[0].VpcSecurityGroupId' --output text)"

case "$MODE" in
  drill)
    snapshot="$(aws rds describe-db-snapshots --db-instance-identifier "$SOURCE" \
      --query 'reverse(sort_by(DBSnapshots,&SnapshotCreateTime))[0].DBSnapshotIdentifier' --output text)"
    echo "Restoring snapshot $snapshot to $SCRATCH"
    aws rds restore-db-instance-from-db-snapshot --db-instance-identifier "$SCRATCH" \
      --db-snapshot-identifier "$snapshot" --db-subnet-group-name "$subnet_group" \
      --vpc-security-group-ids "$sg" --no-multi-az --no-publicly-accessible >/dev/null
    ;;
  restore)
    TIME="${3:?restore needs an ISO-8601 time, e.g. 2026-12-10T08:00:00Z}"
    SCRATCH="${SOURCE}-pitr-${STAMP}"
    echo "Point-in-time restore of $SOURCE at $TIME to $SCRATCH"
    aws rds restore-db-instance-to-point-in-time --source-db-instance-identifier "$SOURCE" \
      --target-db-instance-identifier "$SCRATCH" --restore-time "$TIME" \
      --db-subnet-group-name "$subnet_group" --vpc-security-group-ids "$sg" --no-publicly-accessible >/dev/null
    ;;
  *) echo "unknown mode $MODE" >&2; exit 2 ;;
esac

aws rds wait db-instance-available --db-instance-identifier "$SCRATCH"
endpoint="$(aws rds describe-db-instances --db-instance-identifier "$SCRATCH" \
  --query 'DBInstances[0].Endpoint.Address' --output text)"
echo "Available at $endpoint after $(( $(date +%s) - START )) s"

echo "Checks to run from a task inside the VPC (the instance is private):"
echo "  psql \"host=$endpoint dbname=payops360 sslmode=require\" -c 'SELECT max(version::int) FROM flyway_schema_history'"
echo "  psql ... -c 'SELECT count(*) FROM payments; SELECT count(*) FROM audit_logs;'"

if [[ "$MODE" == "drill" ]]; then
  read -r -p "Delete scratch instance $SCRATCH now? [y/N] " answer
  if [[ "$answer" == "y" ]]; then
    aws rds delete-db-instance --db-instance-identifier "$SCRATCH" --skip-final-snapshot --delete-automated-backups >/dev/null
    echo "Deleted. Total drill time $(( $(date +%s) - START )) s. Keep this output as evidence."
  fi
fi
