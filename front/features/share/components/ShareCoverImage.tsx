import Image from "next/image";
import { cn } from "@/shared/lib/cn";

export function ShareCoverImage({ src, className }: { src: string; className: string }) {
  return (
    <div className={cn("relative w-full overflow-hidden rounded-field bg-field", className)}>
      <Image src={src} alt="" fill unoptimized className="object-cover" />
    </div>
  );
}
