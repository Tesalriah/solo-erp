const dates = new Intl.DateTimeFormat("ko-KR", {
  timeZone: "Asia/Seoul",
  dateStyle: "short",
  timeStyle: "medium",
});

export function inventoryDate(value: string | null) {
  return value ? dates.format(new Date(value)) : "—";
}
