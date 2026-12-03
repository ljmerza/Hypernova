// The command-line piece of Hypernova: everything the rest of the product reaches.
export type {
  CheckRow, CliHost, ClaudeLogin, ClientLogRow, CodexFacts, CommandExtra, CommandFlags, ExecOptions, ExecResult,
  IntegrationState, LingerResult, MacService, Machine, Tick as Mark, Os, ParsedCommand, QrCode, QrLevel, ServiceFacts, Tools, WslFacts,
} from './contract.ts'
export { openMachine, realTools, wslFactsFrom } from './machine.ts'
export { parseCommandLine } from './args.ts'
export { boldText, machineDisplayName, printRow, tildePath } from './output.ts'
export { DaemonCallError, daemonCall, daemonHealth, waitUntilAnswering } from './daemon-client.ts'
export {
  NODE_LINE, NODE_SECURITY_FLOORS, checksumIn, chooseNodeRelease, fetchNode, nodeCpuWord, nodeLineOf, nodeServiceable,
  nodeVersionOf, recordNodePath, recordedNodePath, settleNode,
} from './node-runtime.ts'
export { buildToolsMissing, findDaemonIn, holdsDaemon, installOrigin, integrationHome, cleanInstall as npmCi, placeDaemonFiles, terminalModuleWorks } from './program.ts'
export { applyIntegration, claudeAgentsDefault, fetchClaude, locateClaude as findClaude, readClaudeLogin, readClaudeVersion } from './agents.ts'
export {
  CARRIED_VARS, SERVICE_NAME, commandFileText, installUserService, isOurCommandFile, lingerIsOn, removeUserService,
  serviceUnitText, servicePathValue, turnOnLingering, userManagerAnswers, userManagerEnv, userManagerReady, userServiceFacts,
  writeCommandFile,
} from './service.ts'
export { makeQrCode, qrFormatBits, qrTextLines, qrVersionFor } from './qr.ts'
export { isLoopback, listenersOnPort, listeningSockets } from './sockets.ts'
export { readWslNetworking, wslBehindNatFor, wslMachineRows, wslNetworkRow, wslPairingHint } from './wsl.ts'
export { codexRows } from './codex.ts'
export { allChecks } from './checks.ts'
export {
  HELP_TEXT, cmdAutoUpdate, cmdClientLogs, cmdCodex, cmdDoctor, cmdIntegrate, cmdLan, cmdLogs, cmdPair, cmdSetup, cmdStatus,
  cmdUninstall, followLog, runCommand,
} from './commands.ts'
export { timing } from './timing.ts'
