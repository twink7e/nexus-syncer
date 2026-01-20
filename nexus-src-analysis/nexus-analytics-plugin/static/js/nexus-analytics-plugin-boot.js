/*
 * Copyright (c) 2008-present Sonatype, Inc.
 *
 * All rights reserved. Includes the third-party code listed at http://links.sonatype.com/products/nexus/pro/attributions
 * Sonatype and Sonatype Nexus are trademarks of Sonatype, Inc. Apache Maven is a trademark of the Apache Foundation.
 * M2Eclipse is a trademark of the Eclipse Foundation. All other trademarks are the property of their respective owners.
 */
/*global define,NX*/
define('nexus-analytics-plugin-boot', [
  'Nexus/analytics/controller/Analytics'
],
function () {
  NX.log.debug('Module loaded: nexus-analytics-plugin-boot');

  NX.create('Nexus.analytics.controller.Analytics').init();
});