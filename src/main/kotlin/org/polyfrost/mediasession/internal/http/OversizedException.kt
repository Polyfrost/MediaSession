package org.polyfrost.mediasession.internal.http

import java.io.IOException

internal class OversizedException : IOException("response too large")
