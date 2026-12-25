import { mount } from "nsh";
import { Window } from "nsh/desktop";
import { LedgerScreen } from "../src/LedgerScreen";
import { standalone } from "../standalone";

mount(() => <Window id="main">{() => <LedgerScreen platform={standalone(true)} />}</Window>);
