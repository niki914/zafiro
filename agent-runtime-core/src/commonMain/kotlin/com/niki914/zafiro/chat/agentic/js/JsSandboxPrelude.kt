package com.niki914.zafiro.chat.agentic.js

internal object JsSandboxPrelude {
    const val PRELUDE_FILENAME = "zafiro-js-prelude.js"
    const val SCRIPT_FILENAME = "execute_js.js"

    val SOURCE: String = """
(function () {
	"use strict";

	const hostInit = globalThis.__zjs_init;
	const hostEmit = globalThis.__zjs_emit;
	const hostFs = globalThis.__zjs_fs;
	const hostFetch = globalThis.__zjs_fetch;
	const hostSleep = globalThis.__zjs_sleep;
	delete globalThis.__zjs_init;
	delete globalThis.__zjs_emit;
	delete globalThis.__zjs_fs;
	delete globalThis.__zjs_fetch;
	delete globalThis.__zjs_sleep;

	const initData = JSON.parse(hostInit());
	const ErrorCtor = Error;
	const TypeErrorCtor = TypeError;
	const RangeErrorCtor = RangeError;
	const promiseThen = Promise.prototype.then;
	let finished = false;

	function done(ok, payload) {
		if (finished) return;
		finished = true;
		hostEmit("done", ok, payload === undefined ? null : payload);
	}

	function errorText(error) {
		const head = error.message ? error.name + ": " + String(error.message) : String(error.name);
		const frames =
			typeof error.stack === "string"
				? error.stack.split("\n").filter((line) => line.trim() && !line.includes("$PRELUDE_FILENAME"))
				: [];
		return [head, ...frames].join("\n");
	}

	function formatValue(value) {
		if (typeof value === "string") return value;
		if (value instanceof ErrorCtor) return errorText(value);
		if (typeof value === "number" || typeof value === "boolean" || value === null || value === undefined) {
			return String(value);
		}
		try {
			const encoded = JSON.stringify(value);
			return encoded === undefined ? String(value) : encoded;
		} catch {
			return String(value);
		}
	}

	function describeError(error) {
		try {
			if (error instanceof ErrorCtor) {
				return JSON.stringify({
					name: String(error.name),
					message: String(error.message),
					stack: errorText(error),
				});
			}
			return JSON.stringify({ message: String(formatValue(error)) });
		} catch {
			return JSON.stringify({ message: "The script threw a value that cannot be described" });
		}
	}

	function callFs(op, args) {
		const raw = hostFs(op, JSON.stringify(args));
		const envelope = JSON.parse(raw);
		if (envelope.ok) {
			return envelope.value === null ? undefined : envelope.value;
		}
		throw new ErrorCtor(envelope.message || ("fs." + op + " failed"));
	}

	const env = Object.freeze({
		WORKSPACE: initData.env.WORKSPACE,
		SANDBOX: initData.env.SANDBOX,
		CACHE: initData.env.CACHE,
		TOOL_OUTPUT: initData.env.TOOL_OUTPUT,
		SKILLS: initData.env.SKILLS,
		LOGS: initData.env.LOGS,
		DATA: initData.env.DATA,
	});

	const fs = Object.freeze({
		cwd() {
			return callFs("cwd", []);
		},
		ls(path) {
			return callFs("ls", [path === undefined ? null : path]);
		},
		stat(path) {
			return callFs("stat", [path]);
		},
		exists(path) {
			return Boolean(callFs("exists", [path]));
		},
		glob(pattern, base) {
			return callFs("glob", [pattern, base === undefined ? null : base]);
		},
		grep(pattern, path, options) {
			return callFs("grep", [pattern, path === undefined ? null : path, options === undefined ? null : options]);
		},
		read(path, options) {
			return callFs("read", [path, options === undefined ? null : options]);
		},
		readBase64(path) {
			return callFs("readBase64", [path]);
		},
		writeBase64(path, base64) {
			callFs("writeBase64", [path, base64]);
		},
		write(path, content) {
			callFs("write", [path, String(content)]);
		},
		append(path, content) {
			callFs("append", [path, String(content)]);
		},
		edit(path, oldText, newText) {
			callFs("edit", [path, oldText, newText]);
		},
		mkdir(path) {
			callFs("mkdir", [path]);
		},
		rm(path, options) {
			callFs("rm", [path, options === undefined ? null : options]);
		},
		mv(src, dst) {
			callFs("mv", [src, dst]);
		},
		cp(src, dst) {
			callFs("cp", [src, dst]);
		},
	});

	async function fetch(url, options) {
		const normalizedOptions = options === undefined || options === null ? null : JSON.stringify(options);
		const raw = await hostFetch(String(url), normalizedOptions);
		const envelope = JSON.parse(raw);
		if (!envelope.ok) {
			throw new ErrorCtor(envelope.message || "HTTP request failed");
		}
		const data = envelope.value;
		const headers = Object.freeze(Object.assign({}, data.headers));
		return Object.freeze({
			status: data.status,
			ok: Boolean(data.ok),
			headers,
			async text() {
				return data.bodyText;
			},
			async json() {
				return JSON.parse(data.bodyText);
			},
		});
	}

	async function sleep(ms) {
		const duration = Number(ms);
		if (!Number.isFinite(duration) || duration < 0) {
			throw new RangeErrorCtor("sleep(ms) requires a non-negative finite number");
		}
		await hostSleep(Math.floor(duration));
	}

	const BASE64_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
	const BASE64_LOOKUP = new Int16Array(128).fill(-1);
	for (let i = 0; i < BASE64_CHARS.length; i++) {
		BASE64_LOOKUP[BASE64_CHARS.charCodeAt(i)] = i;
	}

	function btoa(input) {
		const str = String(input);
		let out = "";
		let i = 0;
		while (i < str.length) {
			const c1 = str.charCodeAt(i++);
			if (c1 > 255) throw new RangeErrorCtor("btoa: character out of Latin-1 range");
			const hasC2 = i < str.length;
			const c2 = hasC2 ? str.charCodeAt(i++) : 0;
			if (c2 > 255) throw new RangeErrorCtor("btoa: character out of Latin-1 range");
			const hasC3 = i < str.length;
			const c3 = hasC3 ? str.charCodeAt(i++) : 0;
			if (c3 > 255) throw new RangeErrorCtor("btoa: character out of Latin-1 range");
			const triple = (c1 << 16) | (c2 << 8) | c3;
			out += BASE64_CHARS[(triple >> 18) & 63];
			out += BASE64_CHARS[(triple >> 12) & 63];
			out += hasC2 ? BASE64_CHARS[(triple >> 6) & 63] : "=";
			out += hasC3 ? BASE64_CHARS[triple & 63] : "=";
		}
		return out;
	}

	function atob(input) {
		const cleaned = String(input).replace(/[\t\n\f\r ]+/g, "");
		if (cleaned.length % 4 === 1) {
			throw new RangeErrorCtor("atob: invalid base64 string length");
		}
		const padded = cleaned.length % 4 === 0 ? cleaned : cleaned + "=".repeat(4 - (cleaned.length % 4));
		let out = "";
		for (let i = 0; i < padded.length; i += 4) {
			const a = padded.charCodeAt(i);
			const b = padded.charCodeAt(i + 1);
			const c = padded.charCodeAt(i + 2);
			const d = padded.charCodeAt(i + 3);
			const v1 = a < 128 ? BASE64_LOOKUP[a] : -1;
			const v2 = b < 128 ? BASE64_LOOKUP[b] : -1;
			const v3 = c === 61 ? -2 : (c < 128 ? BASE64_LOOKUP[c] : -1);
			const v4 = d === 61 ? -2 : (d < 128 ? BASE64_LOOKUP[d] : -1);
			if (v1 < 0 || v2 < 0 || v3 === -1 || v4 === -1) {
				throw new RangeErrorCtor("atob: invalid base64 character");
			}
			const triple = (v1 << 18) | (v2 << 12) | ((v3 < 0 ? 0 : v3) << 6) | (v4 < 0 ? 0 : v4);
			out += String.fromCharCode((triple >> 16) & 255);
			if (v3 >= 0) out += String.fromCharCode((triple >> 8) & 255);
			if (v4 >= 0) out += String.fromCharCode(triple & 255);
		}
		return out;
	}

	function encodeQueryComponent(str) {
		return encodeURIComponent(String(str)).replace(/[!'()*]/g, (c) => "%" + c.charCodeAt(0).toString(16).toUpperCase()).replace(/%20/g, "+");
	}

	function decodeQueryComponent(str) {
		return decodeURIComponent(String(str).replace(/\+/g, " "));
	}

	class URLSearchParams {
		constructor(init) {
			this._entries = [];
			if (init === undefined || init === null) return;
			if (typeof init === "string") {
				const raw = init.startsWith("?") ? init.slice(1) : init;
				if (!raw) return;
				for (const part of raw.split("&")) {
					if (!part) continue;
					const eq = part.indexOf("=");
					if (eq === -1) {
						this._entries.push([decodeQueryComponent(part), ""]);
					} else {
						this._entries.push([decodeQueryComponent(part.slice(0, eq)), decodeQueryComponent(part.slice(eq + 1))]);
					}
				}
			} else if (init instanceof URLSearchParams) {
				for (const [k, v] of init._entries) this._entries.push([k, v]);
			} else if (Array.isArray(init)) {
				for (const pair of init) {
					if (!Array.isArray(pair) || pair.length !== 2) {
						throw new TypeErrorCtor("URLSearchParams sequence entry must be a [key, value] pair");
					}
					this._entries.push([String(pair[0]), String(pair[1])]);
				}
			} else if (typeof init === "object") {
				for (const key of Object.keys(init)) {
					this._entries.push([String(key), String(init[key])]);
				}
			}
		}
		get size() { return this._entries.length; }
		append(name, value) { this._entries.push([String(name), String(value)]); }
		delete(name) {
			const key = String(name);
			this._entries = this._entries.filter(([k]) => k !== key);
		}
		get(name) {
			const key = String(name);
			const found = this._entries.find(([k]) => k === key);
			return found ? found[1] : null;
		}
		getAll(name) {
			const key = String(name);
			return this._entries.filter(([k]) => k === key).map(([, v]) => v);
		}
		has(name) {
			const key = String(name);
			return this._entries.some(([k]) => k === key);
		}
		set(name, value) {
			const key = String(name);
			const val = String(value);
			let replaced = false;
			const next = [];
			for (const entry of this._entries) {
				if (entry[0] === key) {
					if (!replaced) {
						next.push([key, val]);
						replaced = true;
					}
				} else {
					next.push(entry);
				}
			}
			if (!replaced) next.push([key, val]);
			this._entries = next;
		}
		sort() {
			this._entries.sort((a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0));
		}
		entries() { return this._entries.map(([k, v]) => [k, v])[Symbol.iterator](); }
		keys() { return this._entries.map(([k]) => k)[Symbol.iterator](); }
		values() { return this._entries.map(([, v]) => v)[Symbol.iterator](); }
		forEach(callback, thisArg) {
			for (const [k, v] of this._entries) callback.call(thisArg, v, k, this);
		}
		toString() {
			return this._entries.map(([k, v]) => encodeQueryComponent(k) + "=" + encodeQueryComponent(v)).join("&");
		}
		[Symbol.iterator]() { return this.entries(); }
	}

	const consoleObj = {};
	for (const level of ["log", "info", "warn", "error", "debug"]) {
		consoleObj[level] = (...args) => {
			if (finished) return;
			hostEmit("console", args.map(formatValue).join(" "));
		};
	}
	Object.freeze(consoleObj);

	Object.defineProperty(globalThis, "env", { value: env, enumerable: true, writable: false, configurable: false });
	Object.defineProperty(globalThis, "fs", { value: fs, enumerable: true, writable: false, configurable: false });
	Object.defineProperty(globalThis, "fetch", { value: fetch, enumerable: true, writable: false, configurable: false });
	Object.defineProperty(globalThis, "sleep", { value: sleep, enumerable: true, writable: false, configurable: false });
	Object.defineProperty(globalThis, "btoa", { value: btoa, enumerable: true, writable: false, configurable: false });
	Object.defineProperty(globalThis, "atob", { value: atob, enumerable: true, writable: false, configurable: false });
	Object.defineProperty(globalThis, "URLSearchParams", { value: URLSearchParams, enumerable: true, writable: false, configurable: false });
	Object.defineProperty(globalThis, "console", { value: consoleObj, enumerable: true, writable: false, configurable: false });

	let runnerConsumed = false;
	Object.defineProperty(globalThis, "__zjs_run", {
		value: function (fn) {
			if (runnerConsumed) throw new ErrorCtor("Runner already consumed");
			runnerConsumed = true;
			let promise;
			try {
				promise = fn();
			} catch (error) {
				done(false, describeError(error));
				return undefined;
			}
			return promiseThen.call(
				promise,
				(value) => {
					let encoded;
					try {
						encoded = value === undefined ? undefined : JSON.stringify(value);
					} catch (error) {
						done(false, describeError(error));
						return;
					}
					done(true, encoded);
				},
				(error) => {
					done(false, describeError(error));
				},
			);
		},
		enumerable: false,
		writable: false,
		configurable: false,
	});
})();
""".trimIndent()
}
