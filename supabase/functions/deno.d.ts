// Ambient type definitions for Deno runtime in Supabase Edge Functions.
// Enables VS Code TypeScript language server to provide IntelliSense and eliminate red squiggles.

declare namespace Deno {
  interface Env {
    get(key: string): string | undefined;
    set(key: string, value: string): void;
    delete(key: string): void;
    has(key: string): boolean;
    toObject(): Record<string, string>;
  }

  export const env: Env;

  export interface ServeOptions {
    port?: number;
    hostname?: string;
    signal?: AbortSignal;
    onListen?: (params: { port: number; hostname: string }) => void;
    onError?: (error: unknown) => Response | Promise<Response>;
  }

  export function serve(
    handler: (req: Request) => Response | Promise<Response>
  ): void;

  export function serve(
    options: ServeOptions,
    handler: (req: Request) => Response | Promise<Response>
  ): void;
}

declare module "npm:*" {
  const content: any;
  export = content;
}

