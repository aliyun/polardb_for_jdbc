/* POLAR DIFF */
/*
 * See the LICENSE file in the project root for more information.
 */

package org.postgresql.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.postgresql.core.v3.QueryExecutorImpl;

import org.junit.jupiter.api.Test;

class PolarDateOidTest {
  @Test
  void mapsOnlyOracleDateAndItsArrayOids() {
    assertEquals(Oid.TIMESTAMP, QueryExecutorImpl.polarMapTypeOid(9002));
    assertEquals(Oid.TIMESTAMP_ARRAY, QueryExecutorImpl.polarMapTypeOid(9005));
    assertEquals(Oid.TIMESTAMP_ARRAY, QueryExecutorImpl.polarMapTypeOid(9008));
    assertEquals(Oid.DATE, QueryExecutorImpl.polarMapTypeOid(Oid.DATE));
    assertEquals(Oid.DATE_ARRAY, QueryExecutorImpl.polarMapTypeOid(Oid.DATE_ARRAY));
    assertEquals(Oid.UNSPECIFIED, QueryExecutorImpl.polarMapTypeOid(Oid.UNSPECIFIED));
  }
}
/* POLAR END */
