/*
 * Copyright 2026 the original author or authors.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.openrewrite.allegrograph;

/**
 * The parts of RDF4J 2.4 and AllegroGraph client 3.0 the tests use, as neither is on the test classpath.
 */
final class AllegroGraph3Stubs {

    private AllegroGraph3Stubs() {
    }

    static final String[] SOURCES = {
      """
      package org.eclipse.rdf4j;
      public abstract class OpenRDFException extends RuntimeException {}
      """,
      """
      package org.eclipse.rdf4j;
      public abstract class RDF4JException extends OpenRDFException {}
      """,
      """
      package org.eclipse.rdf4j.model;
      public interface Value {}
      """,
      """
      package org.eclipse.rdf4j.model;
      public interface Resource extends Value {}
      """,
      """
      package org.eclipse.rdf4j.model;
      public interface IRI extends Resource {}
      """,
      """
      package org.eclipse.rdf4j.model;
      @Deprecated
      public interface URI extends IRI {}
      """,
      """
      package org.eclipse.rdf4j.model;
      public interface Statement {}
      """,
      """
      package org.eclipse.rdf4j.model;
      public interface ValueFactory {
          IRI createIRI(String iri);
          @Deprecated
          URI createURI(String uri);
      }
      """,
      """
      package org.eclipse.rdf4j.model.impl;
      import org.eclipse.rdf4j.model.*;
      public abstract class AbstractValueFactory implements ValueFactory {
          public IRI createIRI(String iri) { return null; }
          public URI createURI(String uri) { return null; }
      }
      """,
      """
      package org.eclipse.rdf4j.model.impl;
      public class SimpleValueFactory extends AbstractValueFactory {
          protected SimpleValueFactory() {}
          public static SimpleValueFactory getInstance() { return null; }
      }
      """,
      """
      package org.eclipse.rdf4j.model.impl;
      @Deprecated
      public class ValueFactoryImpl extends SimpleValueFactory {
          public ValueFactoryImpl() {}
          public static ValueFactoryImpl getInstance() { return null; }
      }
      """,
      """
      package org.eclipse.rdf4j.model.vocabulary;
      import org.eclipse.rdf4j.model.IRI;
      public class XMLSchema {
          public static final IRI STRING = null;
      }
      """,
      """
      package org.eclipse.rdf4j.query.impl;
      public class DatasetImpl {
          public DatasetImpl() {}
      }
      """,
      """
      package org.eclipse.rdf4j.common.iteration;
      public interface Iteration<E, X extends Exception> {
          boolean hasNext() throws X;
          E next() throws X;
      }
      """,
      """
      package org.eclipse.rdf4j.common.iteration;
      public interface CloseableIteration<E, X extends Exception> extends Iteration<E, X>, AutoCloseable {
          void close() throws X;
      }
      """,
      """
      package org.eclipse.rdf4j.repository;
      public class RepositoryException extends org.eclipse.rdf4j.RDF4JException {}
      """,
      """
      package org.eclipse.rdf4j.repository;
      public interface RepositoryConnection {}
      """,
      """
      package org.eclipse.rdf4j.repository;
      public interface Repository {
          void initialize() throws RepositoryException;
          RepositoryConnection getConnection() throws RepositoryException;
      }
      """,
      """
      package com.franz.agraph.repository;
      public class AGRepositoryConnection implements org.eclipse.rdf4j.repository.RepositoryConnection {}
      """,
      """
      package com.franz.agraph.repository;
      public class AGRepository implements org.eclipse.rdf4j.repository.Repository {
          public void initialize() {}
          public AGRepositoryConnection getConnection() { return null; }
      }
      """,
      """
      package com.franz.agraph.repository;
      public class AGCatalog {
          public AGRepository createRepository(String repositoryID) { return null; }
      }
      """,
      """
      package com.franz.agraph.repository;
      public class AGServer {
          public AGServer(String serverURL, String username, String password) {}
          public AGCatalog getCatalog() { return null; }
      }
      """,
      """
      package org.apache.jena.graph;
      public interface GraphMaker {}
      """,
      """
      package org.apache.jena.rdf.model;
      public interface ModelMaker {}
      """,
      """
      package com.franz.agraph.jena;
      public class AGGraphMaker implements org.apache.jena.graph.GraphMaker {
          public AGGraphMaker(com.franz.agraph.repository.AGRepositoryConnection conn) {}
      }
      """
    };
}
