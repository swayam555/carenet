package app.carenet.common;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Import;

/** Gives every servlet service the shared error handling without component-scanning this package. */
@AutoConfiguration
@Import(ErrorHandler.class)
public class CommonAutoConfiguration {}
