import { LoaderCircle } from "lucide-react";

export function FullPageStatus({ label }: { label: string }) {
    return (
        <main className="full-page-status" role="status" aria-live="polite">
            <LoaderCircle aria-hidden="true" className="spin" size={19} />
            <span>{label}</span>
        </main>
    );
}
