/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** "1": use the sample data and don't call the backend. */
  readonly VITE_MOCK?: string
}
