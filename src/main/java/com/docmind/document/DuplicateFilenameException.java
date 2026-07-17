package com.docmind.document;

/** Thrown when an upload uses a filename that already exists. Maps to HTTP 409. */
public class DuplicateFilenameException extends RuntimeException {

    public DuplicateFilenameException(String filename) {
        super("A document named '" + filename + "' already exists");
    }
}
