import dotenv from "dotenv";
import { prepareOwnerState } from "./playOwnerState.js";
dotenv.config();
await prepareOwnerState();
await import("./runServer.js");
