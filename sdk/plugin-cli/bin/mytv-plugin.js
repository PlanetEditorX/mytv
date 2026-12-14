#!/usr/bin/env node
import { run } from "../src/cli.js";

run(process.argv.slice(2)).catch((error) => {
    console.error(`\nERROR: ${error.message}`);
    if (process.env.MYTV_DEBUG) {
        console.error(error.stack);
    }
    process.exit(1);
});
