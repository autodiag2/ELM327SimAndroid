# Agent instructions

## Custom Serial Script generation

When a user asks to create, generate, build, author, or modify an ELM327SimAndroid Custom Serial Script JSON file:

1. Read \`doc/CUSTOM_SERIAL_SCRIPT_V1.md\` before generating or editing the script.
2. Treat that document as the canonical user/agent reference for the schema, version, block types, content fields, expressions, execution semantics, and layout rules.
3. Generate strict JSON using schema \`autodiag/sim/elm327/serialscript\` and version \`1.0\`. Do not infer a new schema version or inspect source code to guess undocumented block fields.
4. Write explicit block coordinates and container-relative child coordinates. Plan the layout using the reference; do not require the user to run Actions → Display → Auto Format.
5. Preserve source metadata in the top-level \`sources\` array. Use real references; do not invent vehicle-specific commands, addresses, signal paths, or response encodings.
6. Validate all block IDs, flow references, container child references, command payloads, and signal bit ranges before returning the JSON.
7. If the reference does not define a required capability or field, state the limitation rather than inventing a value.

The reference is specifically for the currently supported version 1.0 format.