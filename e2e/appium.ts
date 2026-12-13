import os from "node:os";
import path from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { execa, type ResultPromise } from "execa";

export const APPIUM_PORT = Number(process.env.APPIUM_PORT ?? 4723);

if (!process.env.APPIUM_HOME) {
	process.env.APPIUM_HOME = path.join(os.homedir(), ".appium");
}

/**
 * Ensures the given Appium drivers are installed into `APPIUM_HOME` (default `~/.appium`).
 *
 * Each entry is `<name>@<version>`. Pin the version: `appium driver install <name>`
 * installs the latest driver, which may require a newer Appium server than the
 * one in this package (e.g. drivers for Appium 4 refuse to install on Appium 3).
 * A driver installed at another version is uninstalled and replaced.
 */
export async function ensureAppiumDrivers(drivers: string[]): Promise<void> {
	const installed = await listInstalledDrivers();
	for (const spec of drivers) {
		const [name, version] = spec.split("@") as [string, string | undefined];
		const current = installed[name];
		if (current && (!version || current.version === version)) {
			continue;
		}
		if (current) {
			console.log(
				`[appium] replacing driver ${name}@${current.version ?? "?"} with ${spec}`,
			);
			await appium(["driver", "uninstall", name]);
		} else {
			console.log(`[appium] installing driver: ${spec}`);
		}
		await appium(["driver", "install", spec]);
	}
}

function appium(args: string[]) {
	return execa("appium", args, {
		preferLocal: true,
		stdout: "inherit",
		stderr: "inherit",
		timeout: 5 * 60_000,
	});
}

async function listInstalledDrivers(): Promise<
	Record<string, { version?: string } | undefined>
> {
	const { stdout } = await execa(
		"appium",
		["driver", "list", "--installed", "--json"],
		{
			preferLocal: true,
			reject: false,
		},
	);
	try {
		return JSON.parse(stdout || "{}");
	} catch {
		return {};
	}
}

export interface AppiumServer {
	port: number;
	stop: () => Promise<void>;
}

export async function startAppiumServer(
	port = APPIUM_PORT,
): Promise<AppiumServer> {
	console.log(`[appium] starting server on port ${port}`);
	const proc: ResultPromise = execa(
		"appium",
		[
			"--port",
			String(port),
			"--base-path",
			"/",
			"--log-level",
			"error",
			// Lets UiAutomator2 auto-download a chromedriver matching the device's
			// WebView, so the WEBVIEW context can be entered.
			// Appium 3 requires the feature be namespaced by driver (or `*` for all).
			"--allow-insecure",
			"*:chromedriver_autodownload",
		],
		{ preferLocal: true, stdout: "inherit", stderr: "inherit" },
	);
	proc.catch(() => {});

	await waitForAppiumServer(port, 60_000);

	return {
		port,
		stop: async () => {
			proc.kill("SIGTERM");
			await proc.catch(() => {});
		},
	};
}

async function waitForAppiumServer(
	port: number,
	timeoutMs: number,
): Promise<void> {
	const deadline = Date.now() + timeoutMs;
	while (Date.now() < deadline) {
		try {
			const res = await fetch(`http://127.0.0.1:${port}/status`);
			if (res.ok) {
				return;
			}
		} catch {}
		await delay(500);
	}
	throw new Error(
		`Appium server did not become ready on port ${port} within ${timeoutMs}ms`,
	);
}
