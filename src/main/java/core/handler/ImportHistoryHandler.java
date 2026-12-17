package core.handler;

import core.dto.ImportOperationDto;
import core.dto.ItemsDto;
import core.service.ImportHistoryService;
import core.service.ImportFileStorage;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.io.ByteArrayInputStream;

@Path("/imports")
@RequestScoped
@Produces(MediaType.APPLICATION_JSON)
public class ImportHistoryHandler {
    @Inject
    ImportHistoryService history;
    @Inject
    ImportFileStorage files;

    @GET
    public ItemsDto<ImportOperationDto> list() {
        return history.history();
    }

    @GET
    @Path("/{id}/file")
    @Produces("application/yaml")
    public Response viewFile(@PathParam("id") long id) {
        var file = history.file(id);
        var stream = file.objectKey() == null ? new ByteArrayInputStream(file.input()) : files.open(file.objectKey());
        return Response.ok(stream).build();
    }
}
