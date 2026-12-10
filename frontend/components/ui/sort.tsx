"use client";

import { useMemo, useState } from "react";
import { ArrowDown, ArrowUp, ArrowUpDown } from "lucide-react";
import { useTranslations } from "next-intl";
import { cn } from "@/lib/utils";

export type SortDir = "asc" | "desc";
export interface SortState<K extends string> { key: K | null; dir: SortDir }

/**
 * Client-side sorting for lists that are already fully loaded (alerts, incidents, users…).
 * Large server-paged lists (payments) sort on the server instead: use the same SortHeader
 * and send `sort`/`dir` to the API.
 */
export function useSort<T, K extends string>(rows: T[] | undefined, accessors: Record<K, (row: T) => string | number | null | undefined>,
  initial: SortState<K> = { key: null, dir: "asc" }) {
  const [sort, setSort] = useState<SortState<K>>(initial);
  const sorted = useMemo(() => {
    if (!rows) return [];
    if (!sort.key) return rows;
    const get = accessors[sort.key];
    const factor = sort.dir === "asc" ? 1 : -1;
    return [...rows].sort((a, b) => {
      const x = get(a);
      const y = get(b);
      if (x === y) return 0;
      if (x === null || x === undefined) return 1;
      if (y === null || y === undefined) return -1;
      return (typeof x === "number" && typeof y === "number" ? x - y : String(x).localeCompare(String(y))) * factor;
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rows, sort]);
  const toggle = (key: K) =>
    setSort((s) => (s.key === key ? { key, dir: s.dir === "asc" ? "desc" : "asc" } : { key, dir: "asc" }));
  return { rows: sorted, sort, toggle, setSort };
}

/**
 * Accessible sortable column header: a button inside the <th>, with aria-sort on the cell.
 * Render as the content of a table header cell: <SortHeader ... /> replaces <th>.
 */
export function SortHeader<K extends string>({ label, column, sort, onSort, className, align = "start" }: {
  label: React.ReactNode; column: K; sort: SortState<K>; onSort: (key: K) => void; className?: string; align?: "start" | "end";
}) {
  const t = useTranslations("common.table");
  const active = sort.key === column;
  const Icon = !active ? ArrowUpDown : sort.dir === "asc" ? ArrowUp : ArrowDown;
  return (
    <th scope="col" aria-sort={active ? (sort.dir === "asc" ? "ascending" : "descending") : "none"} className={className}>
      <button
        type="button"
        onClick={() => onSort(column)}
        className={cn("inline-flex items-center gap-1 rounded hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-jade-400/60 cursor-pointer",
          align === "end" && "flex-row-reverse", active && "text-foreground")}
        title={t("sortBy", { column: typeof label === "string" ? label : "" })}
      >
        {label}
        <Icon className={cn("h-3 w-3", !active && "opacity-40")} aria-hidden />
      </button>
    </th>
  );
}
