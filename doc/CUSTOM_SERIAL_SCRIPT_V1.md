# Custom Serial Script JSON Format — Version 1.0

This document is the authoring reference for files imported by the ELM327SimAndroid Custom Serial Script editor. It describes the JSON structure, every supported block type, expressions, execution semantics, and layout conventions needed to generate a script without reading the application source.

The format identifier is:

- Schema: \`autodiag/sim/elm327/serialscript\`
- Version: numeric \`1.0\`

The importer currently requires an exact schema and version match. Do not write \`2.0\`, a string version such as \`"1.0"\`, or a different schema.

## 1. Complete document structure

A script is a JSON object with four top-level fields:

| Field | Type | Meaning |
|---|---|---|
| \`schema\` | string | Must be \`autodiag/sim/elm327/serialscript\`. |
| \`version\` | number | Must be \`1.0\`. |
| \`sources\` | array | Optional source/reference metadata. Keep it at the document root, beside \`content\`. |
| \`content\` | object | Contains the block definitions and directed links. |

Minimal valid document:

~~~json
{
  "schema": "autodiag/sim/elm327/serialscript",
  "version": 1.0,
  "sources": [],
  "content": {
    "block": [
      {
        "id": 1,
        "type": "start",
        "content": {
          "name": "Start"
        },
        "view": {
          "x": 40,
          "y": 40
        }
      }
    ],
    "flow": []
  }
}
~~~

### 1.1 Content object

| Field | Type | Meaning |
|---|---|---|
| \`block\` | array of objects | All blocks in the script, including blocks nested inside containers. |
| \`flow\` | array of objects | Directed links between blocks. Each link has integer \`from\` and \`to\` IDs. |

Each block ID must be unique across the entire document, including nested containers. Use positive integers and keep IDs stable when editing an existing script.

A flow link is:

~~~json
{ "from": 1, "to": 2 }
~~~

It means execution can advance from block 1 to block 2. Links are directional. Do not create a link to a Start block. Keep links within a single execution scope: connect sibling blocks to sibling blocks, and connect a container or ECU block to blocks in its parent scope. A container's children have their own independent internal flow.

### 1.2 Block object

Every block object has these fields:

| Field | Type | Required | Meaning |
|---|---|---:|---|
| \`id\` | integer | yes | Unique block ID. |
| \`type\` | string | yes | One of the exact type names in the block reference below. |
| \`content\` | object | yes | Type-specific values. |
| \`view\` | object | no | Position on the canvas: \`x\` and \`y\` numbers. |
| \`advancedMode\` | boolean | no | Persist the block's advanced-settings switch as enabled. Usually omit or set false unless required. |
| \`expressions\` | object | no | Dynamic configuration overrides, keyed by configuration property. See Expressions. |

Example:

~~~json
{
  "id": 2,
  "type": "vehicle_command",
  "content": {
    "name": "Engine speed response",
    "timeoutMs": 0,
    "text": "41 0C 1F 40",
    "interpret_esc": false
  },
  "view": {
    "x": 40,
    "y": 204
  }
}
~~~

Unknown block types are rejected. The importer builds all block models before resolving container membership and links, so a container may refer to a child whose object appears later in the block array. Nevertheless, for readability put container definitions before their children, and use stable, explicit IDs.

### 1.3 Sources metadata

The optional \`sources\` array is for provenance, not runtime behavior. It is not nested inside \`content\`.

Each entry should be an object. There is no fixed set of accepted keys; metadata is preserved and shown in the editor's **Show sources** popup. The popup uses \`title\`, \`name\`, or \`label\` as the heading (in that order), and displays common fields first:

- \`url\`
- \`date\`
- \`published\`
- \`accessed\`
- \`author\`
- \`authors\`
- \`publisher\`
- \`version\`
- \`type\`
- \`vehicle\`
- \`description\`

Any other fields are also displayed. Nested objects and arrays are formatted as JSON. URLs are made clickable.

Recommended format:

~~~json
"sources": [
  {
    "title": "Vehicle service manual",
    "url": "https://example.org/service-manual",
    "date": "2024-06-01",
    "accessed": "2026-12-15",
    "author": "Vehicle manufacturer",
    "type": "Service manual",
    "vehicle": "Example model",
    "description": "Diagnostic request and response reference",
    "pages": "12-14"
  }
]
~~~

Use real sources and dates. Do not invent references. If the script has no external references, use an empty array.

## 2. Block type reference

The type string is case-sensitive. The JSON names below are the canonical names written by the app. A few old names are accepted as import aliases; use the canonical name in newly generated files.

### 2.1 Execution and communication

#### \`start\`

Entry point for an execution scope. It completes immediately and advances along its outgoing links. A scope may contain multiple Start blocks; each starts an independent execution path.

Content:

| Field | Type | Default |
|---|---|---|
| \`name\` | string | \`"Start"\` |

~~~json
{
  "id": 1,
  "type": "start",
  "content": { "name": "Start" }
}
~~~

Start has no incoming port. Never use it as the destination of a flow link.

#### \`delay\`

Waits for a duration, then completes and advances.

| Field | Type | Default | Effect |
|---|---|---:|---|
| \`name\` | string | \`"Delay"\` | Display name. |
| \`timeoutMs\` | integer | \`10\` | Delay duration in milliseconds. |

~~~json
{
  "id": 2,
  "type": "delay",
  "content": {
    "name": "Wait 100 ms",
    "timeoutMs": 100
  }
}
~~~

This field is a duration, not a receive deadline. A value of zero results in an effectively immediate delay.

#### \`send\`

Writes literal bytes to the serial client and then advances. This is for ELM/serial text or binary output, not a diagnostic vehicle payload.

| Field | Type | Default | Effect |
|---|---|---|---|
| \`name\` | string | \`"Send"\` | Display name. |
| \`timeoutMs\` | integer | \`0\` | Serialized compatibility/configuration field; it does not delay this immediate send operation. |
| \`text\` | string | \`""\` | Text/byte template to send. Variable interpolation is performed first. |
| \`interpret_esc\` | boolean | \`true\` | If true, decode supported backslash escapes. If false, encode the resulting text as ISO-8859-1 bytes. |

Supported escapes when \`interpret_esc\` is true:

| Escape | Byte |
|---|---:|
| \`\\r\` | carriage return, 0x0D |
| \`\\n\` | line feed, 0x0A |
| \`\\t\` | tab, 0x09 |
| \`\\0\` | NUL, 0x00 |
| \`\\\\\` | backslash, 0x5C |
| \`\\xHH\` | byte represented by two hexadecimal digits |

Example:

~~~json
{
  "id": 3,
  "type": "send",
  "content": {
    "name": "ELM prompt",
    "timeoutMs": 0,
    "text": "READY\\r\\n>",
    "interpret_esc": true
  }
}
~~~

#### \`recv\`

Waits for incoming serial bytes. On a match, it completes and advances. The match is performed against the bytes received for one input message (normally terminated by CR or CR/LF).

| Field | Type | Default | Effect |
|---|---|---|---|
| \`name\` | string | \`"Recv"\` | Display name. |
| \`timeoutMs\` | integer | \`0\` | Positive value is the deadline for a linked receive block. Zero means no deadline. A root receive block waits indefinitely. |
| \`match\` | string | \`"regex"\` | \`"exact"\` or \`"regex"\`. |
| \`ignoreCase\` | boolean | \`false\` | Case-insensitive comparison / regular expression. |
| \`restartOnUnmatch\` | boolean | \`true\` | On a non-matching message, restart the receive wait rather than consuming the path as a failure. See behavior below. |
| \`text\` | string | \`""\` | Expected text or regular expression. |
| \`interpret_esc\` | boolean | \`true\` | Decode escapes in the expected text/pattern before matching. |

Match modes:

- \`exact\`: compare the full received message with the expected byte sequence. If \`ignoreCase\` is true, compare their ISO-8859-1 text representations without case sensitivity.
- \`regex\`: use a Kotlin/JVM regular expression and succeed when it matches any substring of the received message. If \`interpret_esc\` is true, decode escape sequences before compiling the expression.

A linked receive block with a positive \`timeoutMs\` fails if no matching input arrives before the deadline. A root receive block has no incoming link and waits indefinitely, even when a positive timeout is present. With \`restartOnUnmatch: true\`, a non-matching input restarts the wait; with false, a root receive keeps waiting and a linked receive fails on an unmatching input. If a receive block is followed by a gate, an unmatching message can mark the current path as failed so the gate can evaluate it.

Example:

~~~json
{
  "id": 4,
  "type": "recv",
  "content": {
    "name": "Wait for OK",
    "timeoutMs": 3000,
    "match": "exact",
    "ignoreCase": true,
    "restartOnUnmatch": true,
    "text": "OK\\r",
    "interpret_esc": true
  }
}
~~~

#### \`vehicle_command\`

Builds a vehicle diagnostic response payload. The emulator applies protocol-specific framing and ELM formatting when returning it. The payload is hexadecimal bytes, not ASCII hex text to be transmitted literally.

| Field | Type | Default | Effect |
|---|---|---|---|
| \`name\` | string | \`"Vehicle command"\` | Display name. |
| \`timeoutMs\` | integer | \`0\` | Serialized configuration field; command payload generation is immediate. |
| \`text\` | string | \`""\` | Hexadecimal response payload. |
| \`interpret_esc\` | boolean | \`false\` | Retained for compatibility; vehicle payload parsing is hexadecimal, not escape-decoded serial text. |
| \`signalValue\` | number | signal minimum or \`0\` | Optional current value when a \`customSignal\` configuration is present. |
| \`customSignal\` | object | absent | Optional embedded signal definition. |

Hex payload rules: hexadecimal digits only after removing optional \`0x\` prefixes and separators (whitespace, comma, semicolon, colon, underscore, and hyphen). The compacted string must contain an even number of digits. Use bytes in the diagnostic payload only; do not prepend CAN identifiers or ISO-TP framing bytes unless the diagnostic payload itself requires them. The emulator handles transport framing according to the active ELM state.

~~~json
{
  "id": 5,
  "type": "vehicle_command",
  "content": {
    "name": "Engine speed response",
    "timeoutMs": 0,
    "text": "41 0C 1F 40",
    "interpret_esc": false
  }
}
~~~

The example payload is a Mode 01 PID 0C response. Choose response bytes based on the vehicle-specific command definition and encoding, not just the display name.

Legacy import alias: \`send_obd\`. Always generate \`vehicle_command\`.

#### \`recv_vehicle_commands\`

Receives vehicle diagnostic requests and matches them against a list of configured commands. Unlike \`recv\`, this block understands the active ELM protocol and normalizes CAN/ISO-TP formatting before comparing configured command payloads. Use this block for OBD/vehicle-specific request matching.

| Field | Type | Default | Effect |
|---|---|---|---|
| \`name\` | string | \`"Receive vehicle commands"\` | Display name. |
| \`timeoutMs\` | integer | \`0\` | Positive deadline when this is a linked receive. Zero means no deadline. |
| \`match\` | string | \`"exact"\` | \`"exact"\` or \`"regex"\`, applied to normalized command text. |
| \`ignoreCase\` | boolean | \`true\` | Ignore hexadecimal letter case while matching. |
| \`restartOnUnmatch\` | boolean | \`true\` | Re-arm the receive wait on an unmatching message. |
| \`interpret_esc\` | boolean | \`true\` | Escape handling for configured command patterns. |
| \`commands\` | array | one \`010C\` trigger | Configured requests and optional output routes. |

Each command object:

| Field | Type | Default | Effect |
|---|---|---|---|
| \`command\` | string | \`"010C"\` | Request payload/pattern, e.g. \`"010C"\`, without CAN ID or ISO-TP PCI. |
| \`targetId\` | integer | absent | Destination block ID for this command when multiple command entries are configured. It must identify an outgoing linked block. |
| \`enabled\` | boolean | \`true\` | Whether the command trigger is active. |
| \`buttonLabel\` | string | \`""\` | Label shown on this command's route button in the editor. |

For a single command entry, the block follows all outgoing links and \`targetId\` is not needed. For multiple command entries, assign a valid \`targetId\` to each command so each matching request selects the intended outgoing route. If multiple configured commands match the same input and point to different targets, those selected targets are advanced. An empty or omitted \`commands\` array is restored as the default \`010C\` entry; always provide the intended entries explicitly.

Example with two request routes:

~~~json
{
  "id": 6,
  "type": "recv_vehicle_commands",
  "content": {
    "name": "Select requested PID",
    "timeoutMs": 0,
    "match": "exact",
    "ignoreCase": true,
    "restartOnUnmatch": true,
    "interpret_esc": true,
    "commands": [
      {
        "command": "010C",
        "targetId": 7,
        "enabled": true,
        "buttonLabel": "Engine RPM"
      },
      {
        "command": "010D",
        "targetId": 8,
        "enabled": true,
        "buttonLabel": "Vehicle speed"
      }
    ]
  }
}
~~~

If the block is inside an ECU container, request-address and protocol matching are checked against that ECU before command matching. The configured command is the service/PID-level query; CAN arbitration IDs, headers, and PCI bytes are handled by the active ELM/protocol configuration.

#### \`client_connected\` and \`client_disconnected\`

Wait for a client connection or disconnection event, then complete and advance.

| Field | Type | Default | Effect |
|---|---|---|---|
| \`name\` | string | \`"Client connected"\` / \`"Client disconnected"\` | Display name. |
| \`timeoutMs\` | integer | \`0\` | Positive deadline; zero means wait indefinitely. |

~~~json
{
  "id": 9,
  "type": "client_connected",
  "content": {
    "name": "Wait for client",
    "timeoutMs": 10000
  }
}
~~~

\`client_disconnected\` has the same structure and waits for the corresponding disconnect event.

### 2.2 Vehicle signal responses

#### Signal configuration object

\`customSignal\` is used by \`custom_signal\` and can also be embedded in \`vehicle_command\`. It defines how a physical slider value maps into a bit field in a diagnostic response payload.

| Field | Type | Default when missing on import | Meaning |
|---|---|---:|---|
| \`name\` | string | \`"Signal"\` | Signal display name. |
| \`unit\` | string | \`""\` | Physical unit label. |
| \`min\` | number | \`0\` | Minimum physical value. |
| \`max\` | number | \`255\` | Maximum physical value. |
| \`step\` | number | \`1\` | Slider increment; must be finite and greater than zero. |
| \`byteOffset\` | integer | \`2\` | Zero-based byte index in the payload where the signal field starts. |
| \`bitOffset\` | integer | \`0\` | Bit offset from the start byte; valid range 0–7. |
| \`bitLength\` | integer | \`8\` | Number of bits used; valid range 1–32. |
| \`byteOrder\` | string | \`"LITTLE_ENDIAN"\` | \`"BIG_ENDIAN"\` or \`"LITTLE_ENDIAN"\`. |
| \`bitOrder\` | string | \`"LSB0"\` | \`"MSB0"\` or \`"LSB0"\`; chooses the bit numbering within each byte. |
| \`messageType\` | string | \`"VEHICLE_COMMAND"\` | Signal source family. Supported merger values are \`"OBD"\`, \`"CAN"\`, and \`"VEHICLE_COMMAND"\`. A \`custom_signal\` block is forced to \`"VEHICLE_COMMAND"\`. |
| \`valueRangeManual\` | boolean | \`false\` | UI metadata indicating that the physical range was manually chosen. |
| \`valueStepManual\` | boolean | \`false\` | UI metadata indicating that the step was manually chosen. |

For portable JSON, explicitly write \`byteOrder\` and \`bitOrder\`; the import fallback values can differ from the constructor's UI defaults. Payload offsets are zero-based. The selected field must fit entirely inside the base payload.

The physical value is clamped to \`min..max\`. The signal value expression converts that physical value to an unsigned raw integer; the result is rounded and must fit in \`0..(2^bitLength - 1)\`. The raw bits are then written into the payload while bits outside the signal mask are preserved.

#### \`custom_signal\`

Defines and sends a custom signal encoded into a hexadecimal vehicle response payload. It is a signal-source block and can be linked into a \`signal_multiplexer\`.

| Field | Type | Default |
|---|---|---|
| \`name\` | string | \`"Custom Signal"\` |
| \`text\` | string | \`"410000"\` |
| \`timeoutMs\` | integer | \`0\` |
| \`signalValue\` | number | \`customSignal.min\` |
| \`signalValueExpression\` | string | \`"$input"\` |
| \`customSignal\` | object | default signal configuration |

\`text\` is the complete base response payload before the signal field is written. \`signalValue\` is the current physical value. \`signalValueExpression\` receives the physical value as \`$input\` and must return the raw unsigned integer to encode. It supports the expression language below. Use \`"$input"\` for a 1:1 mapping.

Example: encode a physical value in tenths (e.g. 12.3 becomes raw 123):

~~~json
{
  "id": 10,
  "type": "custom_signal",
  "content": {
    "name": "Battery current",
    "text": "62 11 83 00 00",
    "timeoutMs": 0,
    "signalValue": 12.3,
    "signalValueExpression": "$input * 10",
    "customSignal": {
      "name": "Battery current",
      "unit": "A",
      "min": -100,
      "max": 100,
      "step": 0.1,
      "byteOffset": 3,
      "bitOffset": 0,
      "bitLength": 16,
      "byteOrder": "BIG_ENDIAN",
      "bitOrder": "MSB0",
      "messageType": "VEHICLE_COMMAND",
      "valueRangeManual": true,
      "valueStepManual": true
    }
  }
}
~~~

The example's 16-bit field begins at byte index 3. Its raw mapping must yield a non-negative integer fitting in 16 bits; the example is illustrative and should only be used where the selected physical range and conversion make sense for the real protocol.

#### \`send_signal\`

Sends an existing simulator OBD signal generated by the native simulator. This is not a custom byte-field definition.

| Field | Type | Default | Effect |
|---|---|---|---|
| \`name\` | string | \`"Send signal"\` | Display name. |
| \`signalPath\` | string | \`""\` | Exact signal path returned by the simulator's signal catalogue. |
| \`signalValue\` | number | \`0\` | Physical signal value to generate. |
| \`signalMin\` | number | absent | Optional lower slider-range override. |
| \`signalMax\` | number | absent | Optional upper slider-range override. |

~~~json
{
  "id": 11,
  "type": "send_signal",
  "content": {
    "name": "Engine speed",
    "signalPath": "engine.speed",
    "signalValue": 1000,
    "signalMin": 0,
    "signalMax": 8000
  }
}
~~~

The path must exist in the active simulator's signal catalogue. Do not invent paths. Prefer \`custom_signal\` when the required response is vehicle-specific and is not an existing native simulator signal. \`send_signal\` uses the signal's native OBD response encoder and can be used as an input to a signal multiplexer.

#### \`signal_multiplexer\`

Combines compatible incoming signal-source blocks into one vehicle response. Connect signal source blocks to the multiplexer with links ending at the multiplexer; connect the multiplexer to the next execution block using its outgoing link.

| Field | Type | Default | Effect |
|---|---|---|---|
| \`name\` | string | \`"Signal multiplexer"\` | Display name. |
| \`timeoutMs\` | integer | \`0\` | Serialized field shown in advanced settings. The current gate-wait execution path does not enforce it as a deadline; do not depend on it for timeout behavior. |
| \`text\` | string | \`""\` | Reserved compatibility field; leave empty. |
| \`interpret_esc\` | boolean | \`false\` | Reserved compatibility field; leave false. |
| \`optimizeMultipleObdPids\` | boolean | \`false\` | Enable special multi-PID OBD response optimization. |

Normal merge mode (\`optimizeMultipleObdPids: false\`):

- Every source must produce a response of the same length and compatible message type.
- The unmodified baseline bytes must agree outside the bits owned by signal masks.
- Signal masks must not overlap.
- Each source's selected signal bits are merged into one response payload.

Optimized multi-PID mode (\`true\`):

- Intended for compatible Mode 01 (service 01) or Mode 02 (service 02) OBD signals over CAN.
- Supports at most six distinct PID sources.
- The requested command set must exactly match the linked source PID set.
- Do not use this mode for arbitrary vehicle-command payloads or mixed message types.

All linked source blocks must be signal sources: \`send_signal\`, \`custom_signal\`, or a \`vehicle_command\` with an embedded \`customSignal\`.

~~~json
{
  "id": 12,
  "type": "signal_multiplexer",
  "content": {
    "name": "Merge response signals",
    "timeoutMs": 0,
    "text": "",
    "interpret_esc": false,
    "optimizeMultipleObdPids": false
  }
}
~~~

### 2.3 Containers and ECU addressing

#### \`container\`

A visual and execution container. Its children are ordinary blocks listed in the container's \`content.blocks\` array. The child blocks remain separate entries in the global \`content.block\` array and are positioned relative to the container.

| Field | Type | Default |
|---|---|---|
| \`name\` | string | \`""\` |
| \`blocks\` | array of integer IDs | \`[]\` |

~~~json
{
  "id": 20,
  "type": "container",
  "content": {
    "name": "Battery diagnostics",
    "blocks": [21, 22, 23]
  },
  "view": {
    "x": 400,
    "y": 40
  }
}
~~~

Rules:

- Every child ID in \`blocks\` must exist in the global block array.
- A child belongs to at most one container. Do not use self-references or containment cycles.
- A nested regular container is allowed.
- Use \`view.x\` and \`view.y\` on each child for its position relative to its immediate parent container.
- Links within the child scope connect child siblings. The container's parent-scope links connect to the container block itself.
- When a container executes, its child scope is started. Explicit Start blocks inside the container are recommended.
- The container completes when its child execution paths have completed; a failed child causes the container to fail.

Do not also serialize a \`parent\` field on a child. Parent relationships are rebuilt from each container's \`content.blocks\` list.

#### \`ecu\`

An ECU container is a specialized container that scopes diagnostic requests and responses to a protocol and address mapping.

| Field | Type | Default | Effect |
|---|---|---|---|
| \`name\` | string | \`""\` | ECU label. |
| \`blocks\` | array of integer IDs | \`[]\` | Child block IDs, same rules as \`container\`. |
| \`queryAddresses\` | string | \`""\` | Tester/request destination address pattern(s). |
| \`responseAddress\` | string | \`""\` | ECU response address(es). |
| \`protocols\` | array of integers | \`[]\` | Allowed ELM protocol numbers. Empty means any protocol. |
| \`waitForProtocol\` | boolean | \`true\` | If the current protocol is not allowed, wait for a matching protocol instead of failing immediately. |

Supported protocol/address families:

| ELM protocol | Address family | Default query address | Default response address |
|---:|---|---|---|
| 1, 2, 3 | K-line | \`F1\` | \`6A\` |
| 4, 5 | K-line | \`F1\` | \`33\` |
| 6, 8, 11, 12 | CAN 11-bit | \`7DF\` | \`7E8\` |
| 7, 9 | CAN 29-bit | \`18DB33F1\` | \`18DAF110\` |
| 10 | CAN 29-bit | \`18EAFFF9\` | \`18E8FF00\` |

Address syntax:

- K-line address: two hexadecimal digits, e.g. \`F1\` or \`6A\`.
- CAN 11-bit address: three hexadecimal digits, e.g. \`7DF\` or \`7E8\`.
- CAN 29-bit address: eight hexadecimal digits, e.g. \`18DB33F1\`.
- A short two-digit response address is also accepted for CAN 29-bit addressing and is combined with the request context.
- Query address patterns may contain \`?\` wildcard nibbles. Response addresses must be concrete hexadecimal addresses.
- Multiple tokens may be separated by spaces, commas, or semicolons. Prefer one address per address family; multiple same-family entries are ambiguous and the first matching token is selected.

Blank query or response addresses use the defaults for the active protocol. Explicitly set both fields when modeling a non-default ECU. Choose the address family to match the selected protocol. An ECU's response address is not the tester address.

Nested ECU containers are invalid. Do not put an \`ecu\` block inside another \`ecu\` block. A regular \`container\` may contain an ECU container.

Example:

~~~json
{
  "id": 30,
  "type": "ecu",
  "content": {
    "name": "Battery controller",
    "blocks": [31, 32, 33],
    "queryAddresses": "79A",
    "responseAddress": "7A2",
    "protocols": [6],
    "waitForProtocol": true
  },
  "view": {
    "x": 400,
    "y": 40
  }
}
~~~

This example uses 11-bit CAN addresses. Replace them with verified addresses for the target vehicle. If the current ELM protocol is outside \`protocols\`, \`waitForProtocol: true\` waits until it changes to an allowed protocol; false marks the ECU path failed and allows failure-aware downstream gates to evaluate.

### 2.4 Logic, branching, and diagnostics

#### \`and\`, \`or\`, \`xor\`, \`not\`, and \`join\`

These are gate blocks. Their incoming flow links define their inputs; their content only contains a display name.

~~~json
{
  "id": 40,
  "type": "and",
  "content": { "name": "All requests completed" }
}
~~~

Semantics:

| Type | Completes successfully when | Fails when |
|---|---|---|
| \`and\` | Every incoming block succeeds. | Any incoming block fails. |
| \`or\` | At least one incoming block succeeds, after all incoming paths have finished. | All incoming blocks fail. |
| \`xor\` | Exactly one incoming block succeeds, after all incoming paths have finished. | No input succeeds or more than one succeeds. |
| \`not\` | All incoming blocks fail. | Any incoming block succeeds. |
| \`join\` | All incoming paths have finished, regardless of success/failure. | It does not fail based on its input states. |

Gate outcomes are evaluated after all inputs have reached a final state. A gate with no inputs is not useful; always connect at least one incoming block.

Use \`join\` to synchronize branches before continuing. Use the other gates to select downstream success/failure behavior. If a preceding block fails, normal flow advancement only continues into gate blocks unless the failure is explicitly handled.

#### \`path_router\`

A router has one outgoing link per selectable branch. The editor displays path buttons for the outgoing targets. A disabled path is skipped during execution.

| Field | Type | Default | Effect |
|---|---|---|---|
| \`name\` | string | \`"Path router"\` | Display name. |
| \`disabledPaths\` | array of integer IDs | \`[]\` | Outgoing target block IDs currently disabled. |
| \`buttonLabels\` | object | \`{}\` | Map from target ID as a string to the displayed button label. |

~~~json
{
  "id": 41,
  "type": "path_router",
  "content": {
    "name": "Select operation",
    "disabledPaths": [43],
    "buttonLabels": {
      "42": "Read battery",
      "43": "Read charger"
    }
  }
}
~~~

Every ID in \`disabledPaths\` and every key in \`buttonLabels\` should identify an actual outgoing target. If a path is enabled/disabled in the UI, the ID is stored in \`disabledPaths\`. The button label is optional; the UI has a numeric fallback. Flow links define which routes exist.

#### \`log\`

Appends a message to the script's execution log and advances.

| Field | Type | Default | Effect |
|---|---|---|---|
| \`name\` | string | \`"Log"\` | Display name. |
| \`text\` | string | \`""\` | Message template; variable interpolation is applied. |
| \`level\` | string | \`"debug"\` | One of \`"none"\`, \`"error"\`, \`"warning"\`, \`"info"\`, \`"debug"\`. |

~~~json
{
  "id": 42,
  "type": "log",
  "content": {
    "name": "Trace request",
    "text": "Received command: $lastCommand",
    "level": "info"
  }
}
~~~

#### \`variable_write\`

Evaluates a value expression and assigns the result to a script variable. It then advances.

| Field | Type | Default | Effect |
|---|---|---|---|
| \`name\` | string | \`"Write variable"\` | Display name. |
| \`variable\` | string | \`""\` | Variable name to assign. |
| \`value\` | string | \`""\` | Expression to evaluate. |

Variable names must match \`[A-Za-z_][A-Za-z0-9_]*\`. Do not assign to the engine-managed names \`eol\`, \`proto\`, \`spaces\`, \`headers\`, \`protostr\`, or \`input\`.

~~~json
{
  "id": 43,
  "type": "variable_write",
  "content": {
    "name": "Calculate raw value",
    "variable": "rawTemperature",
    "value": "($temperature + 40) * 2"
  }
}
~~~

#### \`variable_controller\`

Provides a slider input and computes one or more script variables from that input. Drive definitions are evaluated in array order, so a later drive can refer to a variable created by an earlier drive.

| Field | Type | Default |
|---|---|---|
| \`name\` | string | \`"Variable controller"\` |
| \`inputValue\` | number | \`0\` |
| \`inputMinimum\` | number | \`0\` |
| \`inputMaximum\` | number | \`100\` |
| \`inputAdvancedMode\` | boolean | \`false\` |
| \`drives\` | array | \`[]\` |

The slider value is clamped to \`inputMinimum..inputMaximum\`. Each drive has a \`target\` variable name and one of the following \`type\` values.

**CURVE**

Maps the controller input through piecewise-linear interpolation between points. Values before the first point use its Y value; values after the last point use the last Y value.

| Field | Type | Meaning |
|---|---|---|
| \`type\` | string | \`"CURVE"\`. |
| \`target\` | string | Variable to assign. |
| \`points\` | array | Ordered or unordered points \`{"x": number, "y": number}\`; the app sorts by X. In the exported normalized representation, Y values are fractions from 0 to 1. |
| \`minimum\` | number | Physical output minimum. |
| \`maximum\` | number | Physical output maximum. |
| \`normalizedOutput\` | boolean | Use \`true\` for the normalized point representation described here. |
| \`minimumExpression\` | string | Optional dynamic expression for output minimum. |
| \`maximumExpression\` | string | Optional dynamic expression for output maximum. |
| \`xUnit\` | string | Input-axis unit label. |
| \`yUnit\` | string | Output-axis unit label. |
| \`advancedMode\` | boolean | UI advanced-mode state for the drive. |

When \`normalizedOutput\` is true, a point with Y=0 maps to the resolved minimum and Y=1 maps to the resolved maximum. The output is linearly interpolated between points.

~~~json
{
  "type": "CURVE",
  "target": "coolantTemperature",
  "points": [
    { "x": 0, "y": 0.0 },
    { "x": 50, "y": 0.25 },
    { "x": 100, "y": 1.0 }
  ],
  "minimum": -40,
  "maximum": 150,
  "normalizedOutput": true,
  "minimumExpression": "",
  "maximumExpression": "",
  "xUnit": "%",
  "yUnit": "°C",
  "advancedMode": false
}
~~~

Keep every point's X coordinate inside the controller input range. Points outside that range are removed when the controller executes. Provide at least two distinct X points for a useful curve.

**RANDOM**

Returns a uniformly distributed random number in the configured range each time the controller executes.

| Field | Type | Meaning |
|---|---|---|
| \`type\` | string | \`"RANDOM"\`. |
| \`target\` | string | Variable to assign. |
| \`minimum\` | number | Inclusive lower bound. |
| \`maximum\` | number | Upper bound. |
| \`seed\` | integer | Random generator seed; defaults to 0. |

~~~json
{
  "type": "RANDOM",
  "target": "noise",
  "minimum": -1,
  "maximum": 1,
  "seed": 12345
}
~~~

**CYCLE**

Produces a sequence of values. Without a legacy \`values\` array, it interpolates a sequence of \`gearCount\` equally spaced values between \`minimum\` and \`maximum\`. With the default \`reverse: true\`, the sequence ascends and then descends, for example 0, 1, 2, 3, 2, 1, then repeats.

| Field | Type | Meaning |
|---|---|---|
| \`type\` | string | \`"CYCLE"\`. |
| \`target\` | string | Variable to assign. |
| \`minimum\` | number | Sequence minimum. |
| \`maximum\` | number | Sequence maximum. |
| \`gearCount\` | integer | Number of points from minimum to maximum; minimum effective value is 1. |
| \`index\` | integer | Initial sequence index; defaults to 0. |
| \`minimumExpression\` | string | Optional dynamic minimum. |
| \`maximumExpression\` | string | Optional dynamic maximum. |
| \`reverse\` | boolean | Whether to reverse direction at the end of the sequence; defaults to true. |
| \`values\` | array of strings | Optional legacy sequence of expressions. When present, these expressions are evaluated in order instead of using the numeric range. |

~~~json
{
  "type": "CYCLE",
  "target": "gear",
  "minimum": 1,
  "maximum": 5,
  "gearCount": 5,
  "index": 0,
  "minimumExpression": "",
  "maximumExpression": "",
  "reverse": true
}
~~~

**EXPRESSION**

Evaluates an expression and assigns its result to the target variable.

| Field | Type | Meaning |
|---|---|---|
| \`type\` | string | \`"EXPRESSION"\`. |
| \`target\` | string | Variable to assign. |
| \`expression\` | string | Expression to evaluate. |

~~~json
{
  "type": "EXPRESSION",
  "target": "rawValue",
  "expression": "$input * 10"
}
~~~

The expression may also be written as an assignment such as \`"$rawValue = $input * 10"\`; the matching target assignment prefix is stripped before evaluation.

A complete variable controller:

~~~json
{
  "id": 44,
  "type": "variable_controller",
  "content": {
    "name": "Vehicle condition",
    "inputValue": 50,
    "inputMinimum": 0,
    "inputMaximum": 100,
    "inputAdvancedMode": false,
    "drives": [
      {
        "type": "CURVE",
        "target": "coolantTemperature",
        "points": [
          { "x": 0, "y": 0.0 },
          { "x": 100, "y": 1.0 }
        ],
        "minimum": -40,
        "maximum": 150,
        "normalizedOutput": true,
        "minimumExpression": "",
        "maximumExpression": "",
        "xUnit": "%",
        "yUnit": "°C",
        "advancedMode": false
      },
      {
        "type": "EXPRESSION",
        "target": "coolantRaw",
        "expression": "($coolantTemperature + 40) * 2"
      }
    ]
  }
}
~~~

### 2.5 Internal compatibility type: \`shadow\`

\`shadow\` is an internal reference/duplicate representation, not a normal authoring block. It has:

~~~json
{
  "id": 90,
  "type": "shadow",
  "content": {
    "targetId": 5
  }
}
~~~

The target must be an existing non-shadow block. Shadow blocks cannot be used as flow-link sources or destinations. AI agents should not generate shadow blocks unless reproducing an existing script that already uses them.

### 2.6 Accepted legacy type aliases

These aliases are accepted when importing, but exports use the canonical names:

| Accepted alias | Canonical type |
|---|---|
| \`send_obd\` | \`vehicle_command\` |
| \`define_signal\` | \`custom_signal\` |

Do not use aliases in new scripts.

## 3. Expressions and variables

Expressions allow script values to be computed from live simulator/ELM state, earlier script variables, or a signal input. There are two related mechanisms:

1. Text interpolation in text fields such as \`send.text\`, \`vehicle_command.text\`, \`log.text\`, and receive command patterns.
2. Typed per-block configuration overrides in the block's \`expressions\` object.

### 3.1 Variable references and interpolation

- \`$name\` inserts the value of a variable.
- \`${expression}\` evaluates an expression and inserts its result. In JSON, this is written with a dollar sign before the opening brace: \`$\{expression}\`.
- \`$$\` represents a literal dollar sign during interpolation.

Examples:

| Template | Meaning |
|---|---|
| \`"RPM=$rpm"\` | Insert the current \`rpm\` variable. |
| \`"value=$\{rpm / 4}"\` | Insert the evaluated expression. |
| \`"literal $$ sign"\` | Output a literal dollar sign. |

Variables are case-sensitive except for the engine-managed names listed below. Use valid identifiers beginning with a letter or underscore and continuing with letters, digits, or underscores.

### 3.2 Expression operators

Supported operators, from lower to higher precedence:

| Operator(s) | Meaning |
|---|---|
| \`||\` | Boolean OR. |
| \`&&\` | Boolean AND. |
| \`|\` | Boolean OR when both operands are booleans; otherwise integer bitwise OR. |
| \`^\` | Boolean XOR when both operands are booleans; otherwise integer bitwise XOR. |
| \`&\` | Boolean AND when both operands are booleans; otherwise integer bitwise AND. |
| \`==\`, \`!=\` | Equality / inequality. Numeric values compare numerically. |
| \`<\`, \`<=\`, \`>\`, \`>=\` | Numeric comparison, or lexicographic comparison after text conversion. |
| \`+\`, \`-\` | Addition/subtraction. Addition concatenates when either operand is non-numeric. |
| \`*\`, \`/\`, \`%\` | Multiplication, division, remainder. |
| \`**\` | Exponentiation. |
| unary \`!\`, \`+\`, \`-\` | Logical NOT, numeric unary plus/minus. |
| \`(...)\` | Parenthesized expression. |

Supported literals: integer and decimal numbers (including exponent notation), single- or double-quoted strings, \`true\`, \`false\`, and \`null\`.

String escapes inside expression literals include newline, carriage return, tab, slash, quotes, and hexadecimal \`\\xHH\`. There are no general-purpose function calls, property accessors, or ternary operator. Keep expressions to the operators and variable references documented here.

### 3.3 Built-in variables

The following variables are populated from the active ELM/emulator state:

| Variable | Value |
|---|---|
| \`$proto\` | Active ELM protocol number. |
| \`$protostr\` | Active protocol display string. |
| \`$spaces\` | Whether ELM responses are formatted with spaces. |
| \`$headers\` | Whether ELM headers are enabled. |
| \`$eol\` | Configured serial line ending. |
| \`$input\` | Current input value for a variable controller or signal value expression. |
| \`$sim\` | Full simulator state JSON string. |
| \`$sim_json\` | Alias of the simulator state JSON string. |
| \`$sim_schema\` | Simulator state schema. |
| \`$sim_version\` | Simulator state version. |
| \`$sim_ignition\` | Ignition state boolean. |
| \`$sim_elm327\` | ELM327 state JSON string. |

Simulator content fields are also exposed as flattened variables. For example, an ELM field named \`protocol\` becomes \`$sim_elm327_protocol\`; a nested CAN field such as \`autoFormat\` becomes \`$sim_elm327_can_autoFormat\`. JSON arrays expose indexed variables with an underscore and zero-based index. These flattened names reflect the active simulator JSON and can change when that schema changes.

The engine-managed names \`eol\`, \`proto\`, \`spaces\`, \`headers\`, \`protostr\`, and \`input\` are reserved. Do not create variables with those names.

An identifier without a dollar sign is treated as a literal identifier/string unless it resolves as a variable. Use the dollar-prefixed form for variable references to avoid ambiguity.

### 3.4 Dynamic configuration overrides

A block may contain an \`expressions\` object. Each entry has:

| Field | Type | Meaning |
|---|---|---|
| \`expression\` | string | Expression or interpolation template. |
| \`type\` | string | One of \`"STRING"\`, \`"DOUBLE"\`, \`"INTEGER"\`, \`"BOOLEAN"\`. |
| \`fallback\` | string | Static fallback value serialized as text. |

Example:

~~~json
{
  "id": 5,
  "type": "vehicle_command",
  "content": {
    "name": "Dynamic response",
    "timeoutMs": 0,
    "text": "41 0C 00 00",
    "interpret_esc": false
  },
  "expressions": {
    "text": {
      "expression": "41 0C $rpmHigh $rpmLow",
      "type": "STRING",
      "fallback": "41 0C 00 00"
    }
  }
}
~~~

Only store an expression override for a value that actually needs runtime evaluation. If a field is constant, put it directly in \`content\`. The fallback is used if evaluation fails.

Supported configuration keys:

| Key | Expected type | Applies to |
|---|---|---|
| \`name\` | STRING | Any block. |
| \`timeoutMs\` | INTEGER | Timed blocks. |
| \`text\` | STRING | Text blocks. |
| \`interpretEscapes\` | BOOLEAN | Timed text blocks. |
| \`signal.value\` | DOUBLE | Signal-capable blocks. |
| \`input.min\` | DOUBLE | \`variable_controller\`. |
| \`input.max\` | DOUBLE | \`variable_controller\`. |
| \`input.value\` | DOUBLE | \`variable_controller\`. |
| \`signal.min\` | DOUBLE | \`send_signal\` or a vehicle-command block with custom signal. |
| \`signal.max\` | DOUBLE | \`send_signal\` or a vehicle-command block with custom signal. |
| \`signal.step\` | DOUBLE | Vehicle-command block with custom signal. |
| \`signal.byteOffset\` | INTEGER | Vehicle-command block with custom signal. |
| \`signal.bitOffset\` | INTEGER | Vehicle-command block with custom signal. |
| \`signal.bitLength\` | INTEGER | Vehicle-command block with custom signal. |
| \`signal.name\` | STRING | Vehicle-command block with custom signal. |
| \`signal.unit\` | STRING | Vehicle-command block with custom signal. |
| \`signal.path\` | STRING | \`send_signal\`. |
| \`variableName\` | STRING | \`variable_write\`. |
| \`logLevel\` | STRING | \`log\`. |
| \`match\` | STRING | Receive blocks. |
| \`ignoreCase\` | BOOLEAN | Receive blocks. |
| \`pathButtonLabel.<targetId>\` | STRING | \`path_router\`, where the suffix is the outgoing target block ID. |

Configuration expressions are evaluated when the corresponding block executes. Keep the content value as a valid fallback because the expression may be unavailable or invalid at runtime.

Example with a dynamic signal range:

~~~json
{
  "id": 10,
  "type": "custom_signal",
  "content": {
    "name": "Measured voltage",
    "text": "62 11 83 00 00",
    "timeoutMs": 0,
    "signalValue": 12.0,
    "signalValueExpression": "$input * 100",
    "customSignal": {
      "name": "Measured voltage",
      "unit": "V",
      "min": 0,
      "max": 20,
      "step": 0.1,
      "byteOffset": 3,
      "bitOffset": 0,
      "bitLength": 16,
      "byteOrder": "BIG_ENDIAN",
      "bitOrder": "MSB0",
      "messageType": "VEHICLE_COMMAND",
      "valueRangeManual": true,
      "valueStepManual": true
    }
  },
  "expressions": {
    "signal.max": {
      "expression": "$sim_elm327_voltageLimit",
      "type": "DOUBLE",
      "fallback": "20"
    }
  }
}
~~~

## 4. Execution model and flow design

### 4.1 Scopes and entry points

The top-level canvas is one execution scope. Every regular container and ECU container creates another scope for its children.

At the beginning of a scope:

1. If one or more \`start\` blocks exist in that scope, every Start block is an entry point.
2. Otherwise, blocks with no incoming link from a sibling in that scope are entry points.
3. If there are no entry points, the editor reports that there is no execution entry.

For predictable generated scripts, create one explicit Start block per scope unless multiple independent entry points are intentional.

### 4.2 Directed links and branches

A completed block advances along its outgoing links. Multiple outgoing links create parallel execution paths. A failure normally stops that path; failure-aware gate blocks can receive the failed state and decide what happens next.

Common patterns:

- **Linear flow:** Start → Receive → Vehicle command → Log.
- **Branching:** Router → one or more linked operation blocks.
- **Synchronization:** parallel branches → Join → next block.
- **Success/failure logic:** independent operations → AND/OR/XOR/NOT gate → handler.
- **Signal response:** signal source blocks → Signal multiplexer → next block.

A \`signal_multiplexer\` is a gate as well as a response producer. Its incoming links identify source signals. It proceeds only when all linked sources have completed successfully; a failed source makes the multiplexer fail.

### 4.3 ECU and container scopes

A container is both a visual grouping and an execution unit. Its child flow executes when the parent-scope path reaches the container. On completion, the container advances along its parent-scope outgoing links.

Use container membership, not links, to define parent-child containment. For example:

- \`container.content.blocks = [21, 22, 23]\` means those blocks are its children.
- \`flow: 21 → 22\` means those two child blocks are connected inside that container.
- \`flow: 20 → 30\` means container 20 advances to sibling block 30 in its parent scope.

Do not link a child block directly to a block in another scope. Do not use an ECU container inside another ECU container.

### 4.4 Receive and response flow

A common vehicle-command script is:

1. A Start block enters a \`recv_vehicle_commands\` block.
2. The receive block waits for a request.
3. A matching request selects its configured route.
4. The route reaches one or more \`vehicle_command\` blocks or a \`signal_multiplexer\`.
5. The response payload is emitted using the active ELM protocol and formatting state.
6. Execution advances or returns to a receive block for the next request.

When a script must answer several commands repeatedly, use a root receive block with links to response paths that eventually return to a receive block, or split paths using explicit routers/gates. Avoid cycles that execute blocks continuously without waiting for input; execution is rate-limited to protect the app.

## 5. Canvas layout specification for generated scripts

The JSON importer restores explicit positions. It does not require the user to run **Actions → Display → Auto format**. AI agents should calculate and write useful coordinates themselves. Auto Format is a fallback for repairing a manually edited or badly overlapping canvas, not a required step in script generation.

### 5.1 Coordinate rules

- Every visible block should have a \`view\` object with numeric \`x\` and \`y\`.
- Root-level block positions are in the top-level canvas coordinate system.
- A block inside a container uses coordinates relative to its immediate container.
- A child inside a nested container is relative to that nested container, not the top-level canvas.
- \`x\` increases to the right; \`y\` increases downward.
- Coordinates are layout units used by the canvas, not screen pixels that should be scaled for a particular phone resolution.
- The importer will use fallback positions when \`view\` is omitted, but generated scripts should provide positions for every visible block.

### 5.2 Recommended dimensions and spacing

Actual block sizes are calculated from each block's displayed title and content, so they vary. Use these as planning estimates:

| Element | Planning estimate |
|---|---|
| Ordinary block width | 260 units |
| Ordinary block height | 100–160 units |
| Wider/long-title block | 300–420 units |
| Minimum container width | 260 units |
| Minimum container height | 140 units |
| Root canvas edge margin | 40 units |
| Gap between blocks | 64 units |
| Container child top inset | 80 units |
| Maximum blocks per auto-layout row | 4 |

For a simple linear chain, a safe placement is:

- First block at \`x = 40, y = 40\`.
- Each next block at the same X and \`y = previous y + previous estimated height + 64\`.

For parallel branches, place blocks at the same execution depth on the same row, separated horizontally by the estimated width plus 64. Center shorter rows relative to the widest row. Keep branch outcomes readable and bring them together at a gate or Join where appropriate.

Example for three sequential blocks:

~~~json
"view": { "x": 40, "y": 40 }
~~~

~~~json
"view": { "x": 40, "y": 204 }
~~~

~~~json
"view": { "x": 40, "y": 368 }
~~~

These positions assume an approximate block height of 100 units and a 64-unit vertical gap. Increase the Y spacing for blocks with long titles, sliders, or multi-line summaries.

### 5.3 Container layout

A container includes a title/header region. Start child placement below that region:

- First child: approximately \`x = 40, y = 80\` relative to the container.
- Use the same 64-unit spacing between child blocks.
- Grow the container to cover the rightmost and bottommost children with at least 40 units of padding.
- Avoid placing children above the 80-unit top inset.
- Position nested containers as ordinary child blocks; layout their own children relative to their own coordinate origin.

The app updates container bounds from its children, but explicit child coordinates are still essential. Put the parent container before or near its children in the block array to make the JSON easier to inspect.

### 5.4 Layout graph algorithm (for interoperability)

The app's Auto Format implementation recalculates block dimensions, then lays out each scope independently. Its placement rules are:

1. Build a directed graph from links whose endpoints are in the current scope.
2. Seed Start blocks at depth 0; also seed other blocks with zero incoming links.
3. Traverse outgoing links breadth-first, assigning each newly visited block the source depth plus one.
4. Group nodes by depth, keeping traversal order.
5. Split each depth group into rows of at most four blocks.
6. Center each row within the width of the widest row.
7. Place the first row at the supplied top offset; subsequent rows are separated by the previous row's maximum block height plus 64 units.
8. Use a 40-unit left edge inset. At the top level, the first row's top offset is 40. For container children, it is 80.
9. Any nodes not reached by the graph traversal (for example, nodes in a cycle) are seeded and laid out afterward.

AI agents should prefer acyclic execution flows and explicitly place each block. This algorithm is provided so an agent can mimic the app's fallback behavior when it is useful; do not depend on the user invoking Auto Format.

### 5.5 Layout checklist for AI agents

Before returning generated JSON:

- Give every visible block a unique ID and explicit coordinates.
- Keep sequential blocks in a clear top-to-bottom progression.
- Put parallel branches side by side and keep them at a consistent depth.
- Leave room for larger receive, signal, and container blocks.
- Give every container child coordinates relative to its immediate container.
- Ensure children fit inside their container and do not overlap its title/header area.
- Keep links within the same execution scope.
- Check that every flow endpoint exists and every container child ID exists.
- Do not place separate blocks on top of each other just to save canvas space.
- Do not use Auto Format as a substitute for estimating block sizes and planning the layout.

## 6. Complete examples

### 6.1 Minimal OBD RPM responder

This example listens for Mode 01 PID 0C and returns a fixed engine-speed response. It contains only root-level blocks.

~~~json
{
  "schema": "autodiag/sim/elm327/serialscript",
  "version": 1.0,
  "sources": [],
  "content": {
    "block": [
      {
        "id": 1,
        "type": "start",
        "content": {
          "name": "Start"
        },
        "view": {
          "x": 40,
          "y": 40
        }
      },
      {
        "id": 2,
        "type": "recv_vehicle_commands",
        "content": {
          "name": "Receive OBD request",
          "timeoutMs": 0,
          "match": "exact",
          "ignoreCase": true,
          "restartOnUnmatch": true,
          "interpret_esc": true,
          "commands": [
            {
              "command": "010C",
              "enabled": true,
              "buttonLabel": "Engine RPM"
            }
          ]
        },
        "view": {
          "x": 40,
          "y": 204
        }
      },
      {
        "id": 3,
        "type": "vehicle_command",
        "content": {
          "name": "Engine speed response",
          "timeoutMs": 0,
          "text": "41 0C 1F 40",
          "interpret_esc": false
        },
        "view": {
          "x": 40,
          "y": 368
        }
      }
    ],
    "flow": [
      { "from": 1, "to": 2 },
      { "from": 2, "to": 3 },
      { "from": 3, "to": 2 }
    ]
  }
}
~~~

### 6.2 Container with its own execution scope

This example shows the global block array, container child IDs, relative child positions, and separate parent/child flows.

~~~json
{
  "schema": "autodiag/sim/elm327/serialscript",
  "version": 1.0,
  "sources": [],
  "content": {
    "block": [
      {
        "id": 1,
        "type": "start",
        "content": { "name": "Start" },
        "view": { "x": 40, "y": 40 }
      },
      {
        "id": 20,
        "type": "container",
        "content": {
          "name": "Battery diagnostics",
          "blocks": [21, 22, 23]
        },
        "view": { "x": 360, "y": 40 }
      },
      {
        "id": 30,
        "type": "log",
        "content": {
          "name": "Finished",
          "text": "Battery diagnostic flow finished",
          "level": "info"
        },
        "view": { "x": 360, "y": 300 }
      },
      {
        "id": 21,
        "type": "start",
        "content": { "name": "Battery flow start" },
        "view": { "x": 40, "y": 80 }
      },
      {
        "id": 22,
        "type": "recv_vehicle_commands",
        "content": {
          "name": "Receive battery request",
          "timeoutMs": 0,
          "match": "exact",
          "ignoreCase": true,
          "restartOnUnmatch": true,
          "interpret_esc": true,
          "commands": [
            {
              "command": "221183",
              "enabled": true,
              "buttonLabel": "Battery data"
            }
          ]
        },
        "view": { "x": 40, "y": 244 }
      },
      {
        "id": 23,
        "type": "vehicle_command",
        "content": {
          "name": "Battery data response",
          "timeoutMs": 0,
          "text": "621183028E",
          "interpret_esc": false
        },
        "view": { "x": 40, "y": 408 }
      }
    ],
    "flow": [
      { "from": 1, "to": 20 },
      { "from": 20, "to": 30 },
      { "from": 21, "to": 22 },
      { "from": 22, "to": 23 },
      { "from": 23, "to": 22 }
    ]
  }
}
~~~

The container's \`blocks\` array establishes the parent relationship. The links 21→22→23→22 form the internal flow. The parent-scope flow 1→20→30 does not connect to the child IDs.

### 6.3 ECU-scoped command responder

The ECU container provides the address/protocol context for its children. The addresses shown here are placeholders; use verified values for the target ECU.

~~~json
{
  "schema": "autodiag/sim/elm327/serialscript",
  "version": 1.0,
  "sources": [
    {
      "title": "ECU diagnostic reference",
      "url": "https://example.org/diagnostics",
      "date": "2025-01-01",
      "description": "Replace this example with the actual source used."
    }
  ],
  "content": {
    "block": [
      {
        "id": 1,
        "type": "start",
        "content": { "name": "Start" },
        "view": { "x": 40, "y": 40 }
      },
      {
        "id": 10,
        "type": "ecu",
        "content": {
          "name": "Battery ECU",
          "blocks": [11, 12, 13],
          "queryAddresses": "79A",
          "responseAddress": "7A2",
          "protocols": [6],
          "waitForProtocol": true
        },
        "view": { "x": 40, "y": 204 }
      },
      {
        "id": 11,
        "type": "start",
        "content": { "name": "ECU Start" },
        "view": { "x": 40, "y": 80 }
      },
      {
        "id": 12,
        "type": "recv_vehicle_commands",
        "content": {
          "name": "Receive battery request",
          "timeoutMs": 0,
          "match": "exact",
          "ignoreCase": true,
          "restartOnUnmatch": true,
          "interpret_esc": true,
          "commands": [
            {
              "command": "221183",
              "enabled": true,
              "buttonLabel": "Battery voltage"
            }
          ]
        },
        "view": { "x": 40, "y": 244 }
      },
      {
        "id": 13,
        "type": "vehicle_command",
        "content": {
          "name": "Battery voltage response",
          "timeoutMs": 0,
          "text": "621183028E",
          "interpret_esc": false
        },
        "view": { "x": 40, "y": 408 }
      }
    ],
    "flow": [
      { "from": 1, "to": 10 },
      { "from": 11, "to": 12 },
      { "from": 12, "to": 13 },
      { "from": 13, "to": 12 }
    ]
  }
}
~~~

### 6.4 Multiple vehicle-command branches

For multiple configured commands, each command entry selects a linked target using \`targetId\`. Each target can be a separate response block or a larger branch/container.

~~~json
{
  "schema": "autodiag/sim/elm327/serialscript",
  "version": 1.0,
  "sources": [],
  "content": {
    "block": [
      {
        "id": 1,
        "type": "start",
        "content": { "name": "Start" },
        "view": { "x": 40, "y": 40 }
      },
      {
        "id": 2,
        "type": "recv_vehicle_commands",
        "content": {
          "name": "Dispatch request",
          "timeoutMs": 0,
          "match": "exact",
          "ignoreCase": true,
          "restartOnUnmatch": true,
          "interpret_esc": true,
          "commands": [
            { "command": "010C", "targetId": 3, "enabled": true, "buttonLabel": "RPM" },
            { "command": "010D", "targetId": 4, "enabled": true, "buttonLabel": "Speed" }
          ]
        },
        "view": { "x": 40, "y": 204 }
      },
      {
        "id": 3,
        "type": "vehicle_command",
        "content": {
          "name": "RPM response",
          "timeoutMs": 0,
          "text": "410C1F40",
          "interpret_esc": false
        },
        "view": { "x": 40, "y": 368 }
      },
      {
        "id": 4,
        "type": "vehicle_command",
        "content": {
          "name": "Speed response",
          "timeoutMs": 0,
          "text": "410D32",
          "interpret_esc": false
        },
        "view": { "x": 364, "y": 368 }
      }
    ],
    "flow": [
      { "from": 1, "to": 2 },
      { "from": 2, "to": 3 },
      { "from": 2, "to": 4 },
      { "from": 3, "to": 2 },
      { "from": 4, "to": 2 }
    ]
  }
}
~~~

The example payloads are illustrative. Ensure that each command response uses the protocol-defined positive response service/PID and correct encoded data for the target vehicle.

## 7. Import validation and generation checklist

The importer validates and reconstructs the model before replacing the current script. It checks, among other things:

- Exact schema and version.
- Presence of the \`content\` object.
- Unique block IDs.
- Known block type names.
- Existing container child IDs.
- No self-containing container and no child with multiple parents.
- Existing shadow targets.
- Existing flow source and destination IDs.
- No flow links to or from shadow blocks.
- No duplicate flow links.

Before delivering a generated script, an AI agent should also perform these semantic checks:

1. Parse the output as strict JSON. Do not include comments, trailing commas, or markdown fences in the actual file.
2. Set \`schema\` and \`version\` exactly as specified.
3. Give every block a unique integer ID.
4. Use only supported canonical block types.
5. Include every referenced flow endpoint and every container child ID.
6. Keep flow links within the same scope and maintain container membership separately.
7. Ensure every vehicle command is valid even-length hexadecimal data after interpolation.
8. Ensure every \`recv_vehicle_commands.commands[].targetId\` identifies an outgoing linked target when more than one command is configured.
9. Ensure every ECU's address family matches its protocol list, and use real vehicle-specific addresses.
10. Ensure every signal source payload is long enough for its bit field, the bit range is valid, and the conversion expression yields an unsigned value that fits.
11. Ensure multiplexer inputs have compatible response length/type/baseline and non-overlapping masks, or meet the optimized multi-PID restrictions.
12. Ensure variable names are valid and do not shadow the engine-managed variables.
13. Give every visible block an explicit, non-overlapping \`view\` position. Use container-relative coordinates for children.
14. Preserve source metadata in the root \`sources\` array.

If a task depends on an external diagnostic definition, consult its actual vehicle service documentation or another trustworthy source and record it in \`sources\`. Do not guess ECU addresses, command bytes, response encodings, signal scaling, or signal paths.