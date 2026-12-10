import { toast } from "sonner";
import { errorMessage } from "@/lib/api/client";

/**
 * Feedback toasts. Pass already translated text; errors are translated from their
 * backend error code by errorMessage().
 */
export const notify = {
  success: (message: string, description?: string) => toast.success(message, { description }),
  info: (message: string, description?: string) => toast(message, { description }),
  error: (error: unknown, title?: string) =>
    title ? toast.error(title, { description: errorMessage(error) }) : toast.error(errorMessage(error)),
};
