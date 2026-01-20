/*
 * Copyright (c) 2008-present Sonatype, Inc.
 *
 * All rights reserved. Includes the third-party code listed at http://links.sonatype.com/products/nexus/pro/attributions
 * Sonatype and Sonatype Nexus are trademarks of Sonatype, Inc. Apache Maven is a trademark of the Apache Foundation.
 * M2Eclipse is a trademark of the Eclipse Foundation. All other trademarks are the property of their respective owners.
 */
/*global NX, Ext, Nexus*/

/**
 * Events store.
 *
 * @since 2.8
 */
NX.define('Nexus.analytics.store.Events', {
  extend: 'Ext.data.Store',

  mixins: [
    'Nexus.LogAwareMixin'
  ],

  requires: [
    'Nexus.siesta'
  ],

  statics: {
    /**
     * @public
     */
    PAGE_SIZE: 250
  },

  /**
   * @constructor
   */
  constructor: function () {
    var me = this;

    Ext.apply(me, {
      storeId: 'nx-analytics-store-events',
      autoDestroy: true,
      restful: true,

      proxy: NX.create('Ext.data.HttpProxy', {
        url: Nexus.siesta.basePath + '/analytics/events'
      }),

      reader: NX.create('Ext.data.JsonReader', {
        root: 'events',
        totalProperty: 'total',
        fields: [
          'type',
          'timestamp',
          'sequence',
          'userId',
          'sessionId',
          'attributes'
        ]
      })
    });

    me.constructor.superclass.constructor.call(me);
  }
});