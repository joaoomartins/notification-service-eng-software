package pt.uportalegre.estgd.ei.es.notificationservice.service;

// Who is calling the service. The business logic asks this when it needs the
// identity; it never sees tokens, headers or the security framework.
public interface CurrentApplication {

    String name();
}
