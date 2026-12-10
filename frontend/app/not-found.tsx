import { getTranslations } from "next-intl/server";
import { HomeLink, StatusScreen } from "@/components/feedback/status-screen";

export default async function NotFound() {
  const t = await getTranslations("common.notFound");
  return <StatusScreen code="404" title={t("title")} body={t("body")} actions={<HomeLink label={t("home")} />} />;
}
