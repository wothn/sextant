import type { Kind } from "./domain";

// Wire names are shared with the Android BackupDocument (format 5, database 16).
export interface Item {
  id: string;
  name: string;
  color: number;
  isBuiltIn: boolean;
  isActive: boolean;
  createdAt: number;
}
export interface Category extends Item {
  type: "income" | "expense";
  includeInSpending: boolean;
  parentCategoryId: string | null;
}
export interface Entry {
  id: string;
  type: Kind;
  amountCents: number;
  categoryId: string | null;
  paymentMethodId: string | null;
  description: string;
  transactionDate: number;
  createdAt: number;
  updatedAt: number;
  entryOrigin: "manual" | "accessibility" | "notification";
  automationKind: string | null;
  merchantName: string | null;
  isUserEdited: boolean;
}
export interface Budget {
  categoryId: string;
  startMonth: number;
  onlyThisMonth: boolean;
  amountCents: number;
}
export const cycles = {
  weekly: "每周", monthly: "每月", quarterly: "每季", semiannual: "每半年", yearly: "每年", custom_days: "自定义",
};
export type Cycle = keyof typeof cycles;
export interface Plan {
  id: string;
  name: string;
  amountCents: number;
  cycle: Cycle;
  customDays: number | null;
  anchorDate: number;
  categoryId: string | null;
  paymentMethodId: string | null;
  endedAt: number | null;
  isActive: boolean;
  note: string;
  createdAt: number;
  updatedAt: number;
}
export interface Rule { merchantKey: string; merchantName: string; categoryId: string }
export interface Book {
  categories: Category[];
  paymentMethods: Item[];
  transactions: Entry[];
  budgetRules: Budget[];
  recurringExpenses: Plan[];
  merchantCategoryRules: Rule[];
  settings: { key: string; value: string }[];
}
export function blankBook(): Book {
  return { categories: [], paymentMethods: [], transactions: [], budgetRules: [],
    recurringExpenses: [], merchantCategoryRules: [], settings: [] };
}
export type Theme = "system" | "light" | "dark" | "dynamic";
export type Mutation =
  | { op: "add" | "edit"; entry: Entry; remember: boolean }
  | { op: "delete"; id: string; expected: number }
  | { op: "restore"; id: string }
  | { op: "budget"; rule: Budget }
  | { op: "category"; item: Category; create: boolean }
  | { op: "payment"; item: Item; create: boolean }
  | { op: "plan"; item: Plan; create: boolean }
  | { op: "active"; collection: "payment" | "category" | "plan"; id: string; active: boolean }
  | { op: "remove"; collection: "payment" | "plan" | "merchant"; id: string }
  | { op: "merchant"; id: string; categoryId: string }
  | { op: "theme"; theme: Theme };

export interface Storage {
  read(): Promise<Book>;
  write(command: Mutation): Promise<void>;
  export?(): Promise<string>;
  inspect?(text: string): Promise<Preview>;
  restore?(): Promise<void>;
  discard?(): void;
}
export interface Preview {
  exportedAt: number;
  transactionCount: number;
  categoryCount: number;
  paymentMethodCount: number;
  recurringExpenseCount: number;
  budgetCount: number;
}
export type Intent = { destination: string; id?: string; text?: string };
export interface NativeServices {
  system<T = void>(op: string, payload?: object): Promise<T>;
  agent<T = void>(op: string, payload?: object): Promise<T>;
  on<T>(event: string, listener: (value: T) => void): () => void;
  version: string;
}
export interface Platform {
  storage: Storage;
  saveFile?: (content: string) => Promise<boolean>;
  native?: NativeServices;
  theme?: Theme;
}

export type Interval = "week" | "month" | "year";
export interface Filter {
  query: string;
  type: Kind | "";
  categoryId: string;
  paymentId: string;
  from: string;
  to: string;
  min: string;
  max: string;
  monthOnly: boolean;
}
export function emptyFilter(): Filter {
  return { query: "", type: "", categoryId: "", paymentId: "", from: "", to: "", min: "", max: "", monthOnly: false };
}
