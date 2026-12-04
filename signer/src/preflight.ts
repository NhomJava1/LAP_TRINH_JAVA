import { config } from './config.js';
import { isConfigured, keypair, suiClient } from './sui.js';
import { verifyContractFunctions } from './readiness.js';

if (!isConfigured || !keypair) throw new Error('Sui configuration is missing or invalid');
await verifyContractFunctions(name => suiClient.getMoveFunction({
  packageId: config.packageId, moduleName: config.moduleName, name,
}));
const { object } = await suiClient.getObject({
  objectId: config.adminCapId, include: { json: true },
});
if (object.type !== `${config.packageId}::${config.moduleName}::AdminCap`) {
  throw new Error('AdminCap type does not match configured package');
}
if (object.owner.$kind !== 'AddressOwner' || object.owner.AddressOwner !== keypair.toSuiAddress()) {
  throw new Error('AdminCap must be owned by the configured Signer address');
}
console.log('Sui v2 functions, AdminCap type and ownership verified. Live settlement smoke is still required.');
